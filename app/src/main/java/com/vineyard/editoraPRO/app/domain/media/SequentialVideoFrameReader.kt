package com.vineyard.editoraPRO.app.domain.media

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * True sequential video frame decoder backed by MediaExtractor + MediaCodec (COLOR_FormatYUV420Flexible).
 * Tier 1: Hardware MediaCodec -> Tier 2: Sequential Software MediaCodec (c2.android / OMX.google)
 * -> Tier 3: MediaMetadataRetriever (last resort only).
 * Avoids SurfaceTexture/EGL timeouts, premature flush() bugs, and unpaced EOS blasts on Kirin/Android 10.
 */
class SequentialVideoFrameReader(
    private val videoFile: File,
    private val durationSec: Float,
    private val maxEdge: Int = 1080,
    private val onLog: ((String) -> Unit)? = null
) {
    private val cacheLock = Any()

    @Volatile
    private var isReleased: Boolean = false

    @Volatile
    private var codecUnavailable: Boolean = false

    private var useSoftwareDecoder: Boolean = false
    private var activeCodecName: String = ""
    private var codecHasFedData: Boolean = false
    private var consecutiveHwFailures: Int = 0
    private var loggedActiveCodec: String = ""
    private var lastTimeSec: Float = -1f
    private var lastBitmap: Bitmap? = null

    // Dedicated decode thread for MediaExtractor + MediaCodec
    private var decodeThread: HandlerThread? = null
    private var decodeHandler: Handler? = null

    // Sequential decoder state (accessed strictly on decodeThread)
    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var activeMime: String = ""
    private var videoTrackIndex: Int = -1
    private var rawTrackW: Int = 0
    private var rawTrackH: Int = 0
    private var outW: Int = 0
    private var outH: Int = 0
    private var videoRotation: Int = 0
    private var isBt709: Boolean = true
    private var isFullRange: Boolean = false
    private var currentFramePtsUs: Long = -1L
    private var inputEos: Boolean = false
    private var outputEos: Boolean = false

    // Reusable YUV -> ARGB conversion buffers (accessed strictly on decodeThread)
    private var yBytes: ByteArray? = null
    private var uBytes: ByteArray? = null
    private var vBytes: ByteArray? = null
    private var argbOut: IntArray? = null
    private var xMap: IntArray? = null
    private var yMap: IntArray? = null
    private var cachedCropW: Int = 0
    private var cachedCropH: Int = 0
    private var cachedMapOutW: Int = 0
    private var cachedMapOutH: Int = 0
    private var cachedMapRot: Int = -1

    // Last-resort fallback retriever (used only if both hardware & software MediaCodec fail)
    private var fallbackRetriever: MediaMetadataRetriever? = null

    /**
     * Reads a video frame at [timeSec] dynamically on the fly.
     * Steps sequentially forward whenever timestamps advance monotonically, avoiding keyframe re-seeks.
     */
    fun readFrameAt(timeSec: Float): Bitmap? {
        if (isReleased || !videoFile.exists()) return null
        val safeDur = durationSec.coerceAtLeast(0.1f)
        val wrapped = ((timeSec % safeDur) + safeDur) % safeDur
        val clamped = min(max(0f, wrapped), max(0f, safeDur - 0.03f))
        val targetUs = (clamped * 1_000_000f).toLong()

        synchronized(cacheLock) {
            val cached = lastBitmap
            if (cached != null && !cached.isRecycled && lastTimeSec >= 0f && abs(clamped - lastTimeSec) <= 0.016f) {
                return cached.copy(Bitmap.Config.ARGB_8888, true)
            }
        }

        if (!codecUnavailable) {
            val decodedBmp = readWithMediaCodec(targetUs, clamped)
            if (decodedBmp != null) {
                return decodedBmp
            }
        }

        return readWithFallbackRetriever(clamped)
    }

    private fun recordCodecFailure(reason: String, switchToSwImmediately: Boolean = false, forceDisable: Boolean = false) {
        if (forceDisable) {
            codecUnavailable = true
            onLog?.invoke("SeqDecode disabled permanently (${videoFile.name}): $reason — using MediaMetadataRetriever fallback.")
            return
        }
        if (!useSoftwareDecoder && switchToSwImmediately) {
            useSoftwareDecoder = true
            consecutiveHwFailures = 0
            loggedActiveCodec = ""
            onLog?.invoke("SeqDecode HW decoder dropped stream (${videoFile.name}): $reason — switching to sequential software MediaCodec.")
            return
        }
        consecutiveHwFailures++
        if (!useSoftwareDecoder && consecutiveHwFailures >= MAX_CONSECUTIVE_HW_FAILURES) {
            useSoftwareDecoder = true
            consecutiveHwFailures = 0
            loggedActiveCodec = ""
            onLog?.invoke("SeqDecode HW failed ${MAX_CONSECUTIVE_HW_FAILURES}x (${videoFile.name}): $reason — switching to sequential software MediaCodec.")
        } else if (useSoftwareDecoder && consecutiveHwFailures >= MAX_CONSECUTIVE_SW_FAILURES) {
            codecUnavailable = true
            onLog?.invoke("SeqDecode SW disabled after $consecutiveHwFailures consecutive failures (${videoFile.name}): $reason — using MediaMetadataRetriever fallback.")
        } else {
            val tier = if (useSoftwareDecoder) "SW" else "HW"
            onLog?.invoke("SeqDecode $tier transient retry $consecutiveHwFailures (${videoFile.name}): $reason")
        }
    }

    private fun storeAndCreateBitmap(pixels: IntArray, w: Int, h: Int, clampedSec: Float): Bitmap {
        synchronized(cacheLock) {
            var reusable = lastBitmap
            if (reusable == null || reusable.isRecycled || !reusable.isMutable || reusable.width != w || reusable.height != h) {
                if (reusable != null && !reusable.isRecycled) reusable.recycle()
                reusable = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                lastBitmap = reusable
            }
            reusable.setPixels(pixels, 0, w, 0, 0, w, h)
            lastTimeSec = clampedSec
        }
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return outBmp
    }

    private fun readWithMediaCodec(targetUs: Long, clampedSec: Float): Bitmap? {
        val handler = ensureDecodeThread() ?: return null
        if (Thread.currentThread() === decodeThread) {
            return decodeFrameOnThread(targetUs, clampedSec)
        }
        val resultRef = AtomicReference<Bitmap?>(null)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                if (!isReleased) {
                    resultRef.set(decodeFrameOnThread(targetUs, clampedSec))
                }
            } catch (err: Throwable) {
                recordCodecFailure("exception: ${err.message ?: err::class.java.simpleName}")
                releaseCodecOnThread()
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return null
        val completed = runCatching { latch.await(10L, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!completed) {
            recordCodecFailure("decode latch timeout (>10s)")
            return null
        }
        return resultRef.get()
    }

    private fun ensureDecodeThread(): Handler? {
        synchronized(cacheLock) {
            if (isReleased) return null
            if (decodeHandler != null) return decodeHandler
            val decThread = HandlerThread("Editora-SeqDecode", Process.THREAD_PRIORITY_DEFAULT).apply {
                isDaemon = true
                start()
            }
            decodeThread = decThread
            decodeHandler = Handler(decThread.looper)
            return decodeHandler
        }
    }

    private fun decodeFrameOnThread(targetUs: Long, clampedSec: Float): Bitmap? {
        if (isReleased) return null
        if (codec == null && !initCodecOnThread(useSoftware = useSoftwareDecoder)) {
            if (!useSoftwareDecoder) {
                useSoftwareDecoder = true
                consecutiveHwFailures = 0
                releaseCodecOnThread()
                if (!initCodecOnThread(useSoftware = true)) {
                    recordCodecFailure("both HW and SW codec init failed", forceDisable = true)
                    releaseCodecOnThread()
                    return null
                }
            } else {
                recordCodecFailure("SW codec init failed", forceDisable = true)
                releaseCodecOnThread()
                return null
            }
        }

        val ext = extractor ?: return null
        val dec = codec ?: return null

        // Seek only on first access (if target > 0), backward jump, or forward jump > 1.5s
        val needSeek = currentFramePtsUs < 0L ||
            targetUs < currentFramePtsUs - 50_000L ||
            (targetUs - currentFramePtsUs) > 1_500_000L

        if (needSeek) {
            // Never call dec.flush() on a freshly started codec (breaks Kirin/OMX.hisi on Android 10)
            if (codecHasFedData) {
                runCatching { dec.flush() }.onFailure { err ->
                    recordCodecFailure("flush failed: ${err.message}")
                    releaseCodecOnThread()
                    return null
                }
            }
            if (codecHasFedData || targetUs > 0L) {
                ext.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            inputEos = false
            outputEos = false
            currentFramePtsUs = -1L
        }

        val toleranceUs = 16_000L
        val stopPtsUs = max(0L, targetUs - toleranceUs)
        val info = MediaCodec.BufferInfo()
        var renderedBmp: Bitmap? = null
        var samplesFed = 0
        var outCount = 0
        var lastOutFlags = 0
        var lastOutSize = 0
        var lastOutPts = -1L
        val decodeStartMs = SystemClock.elapsedRealtime()
        val deadlineMs = if (needSeek) 8000L else 6000L

        while (!isReleased && (currentFramePtsUs < 0L || currentFramePtsUs < stopPtsUs) && !outputEos) {
            if (SystemClock.elapsedRealtime() - decodeStartMs > deadlineMs) {
                recordCodecFailure("decode deadline exceeded (${deadlineMs}ms, needSeek=$needSeek, samples=$samplesFed, outs=$outCount)")
                releaseCodecOnThread()
                return null
            }

            // Pace input feeding while awaiting the first frame so decoders don't blast straight to EOS
            val maxFeedsThisIter = if (currentFramePtsUs < 0L && samplesFed >= 8) 1 else 4
            if (!inputEos) {
                for (feed in 0 until maxFeedsThisIter) {
                    val inIdx = dec.dequeueInputBuffer(0L)
                    if (inIdx < 0) break
                    val inBuf = dec.getInputBuffer(inIdx)
                    val sampleSize = if (inBuf != null) ext.readSampleData(inBuf, 0) else -1
                    if (sampleSize < 0) {
                        dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEos = true
                        break
                    } else {
                        val sampleTime = ext.sampleTime
                        val sampleFlags = if ((ext.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        dec.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, sampleFlags)
                        codecHasFedData = true
                        samplesFed++
                        ext.advance()
                    }
                }
            }

            val waitUs = if (currentFramePtsUs < 0L && samplesFed >= 12) 10_000L else 2_000L
            var outIdx = dec.dequeueOutputBuffer(info, waitUs)
            while (!isReleased) {
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    applyColorFormat(dec.outputFormat, rawTrackW, rawTrackH)
                    outIdx = dec.dequeueOutputBuffer(info, 0L)
                    continue
                }
                if (outIdx < 0) break

                outCount++
                val ptsUs = info.presentationTimeUs
                lastOutFlags = info.flags
                lastOutSize = info.size
                lastOutPts = ptsUs

                val isCodecConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val isEosFlag = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                if (isEosFlag) {
                    outputEos = true
                }

                if (isCodecConfig || info.size == 0 || (isEosFlag && currentFramePtsUs >= 0L)) {
                    dec.releaseOutputBuffer(outIdx, false)
                } else {
                    val shouldRender = (ptsUs >= stopPtsUs) || isEosFlag
                    if (shouldRender) {
                        val img = runCatching { dec.getOutputImage(outIdx) }.getOrNull()
                        if (img == null) {
                            dec.releaseOutputBuffer(outIdx, false)
                            recordCodecFailure("getOutputImage returned null (size=${info.size}, pts=$ptsUs)")
                            releaseCodecOnThread()
                            return null
                        }
                        val converted = try {
                            convertImageToArgb(img)
                        } finally {
                            img.close()
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                        if (!converted) {
                            recordCodecFailure("YUV image conversion failed")
                            releaseCodecOnThread()
                            return null
                        }
                        currentFramePtsUs = ptsUs
                        renderedBmp = storeAndCreateBitmap(argbOut!!, outW, outH, clampedSec)
                        consecutiveHwFailures = 0
                        val sig = "$activeCodecName:${useSoftwareDecoder}"
                        if (loggedActiveCodec != sig) {
                            loggedActiveCodec = sig
                            val mode = if (useSoftwareDecoder) "SW" else "HW"
                            onLog?.invoke(
                                "SeqDecode $mode active (${videoFile.name}): $activeCodecName ($activeMime), ${cachedCropW}x${cachedCropH} -> ${outW}x${outH}, rot=$videoRotation, bt709=$isBt709, fullRange=$isFullRange"
                            )
                        }
                        break
                    } else {
                        // Skip YUV conversion on intermediate catch-up frames
                        dec.releaseOutputBuffer(outIdx, false)
                        if (ptsUs > currentFramePtsUs) {
                            currentFramePtsUs = ptsUs
                        }
                    }
                }

                if ((currentFramePtsUs >= 0L && currentFramePtsUs >= stopPtsUs) || outputEos) break
                outIdx = dec.dequeueOutputBuffer(info, 0L)
            }
        }

        if (isReleased) return null
        if (renderedBmp != null) return renderedBmp

        // Reuse already rendered frame when stepping on same source cadence (e.g., 24fps source exported at 30fps)
        synchronized(cacheLock) {
            val prev = lastBitmap
            if (prev != null && !prev.isRecycled && currentFramePtsUs >= 0L) {
                lastTimeSec = clampedSec
                consecutiveHwFailures = 0
                return prev.copy(Bitmap.Config.ARGB_8888, true)
            }
        }

        // Empty EOS after feeding the stream means this HW decoder dropped the video (classic Kirin/OMX.hisi issue)
        val droppedWholeStream = samplesFed > 0 && outputEos && lastOutSize == 0
        recordCodecFailure(
            "no frame rendered for targetUs=$targetUs (codec=$activeCodecName, samples=$samplesFed, outs=$outCount, eos=$outputEos, lastFlags=$lastOutFlags, lastSize=$lastOutSize, lastPts=$lastOutPts)",
            switchToSwImmediately = droppedWholeStream && !useSoftwareDecoder
        )
        releaseCodecOnThread()
        return null
    }

    private fun copyPlaneToArray(buf: ByteBuffer, existing: ByteArray?): Pair<ByteArray, Int> {
        buf.rewind()
        val len = buf.remaining()
        val arr = if (existing != null && existing.size >= len) existing else ByteArray(len)
        buf.get(arr, 0, len)
        return arr to len
    }

    private fun ensureCoordinateMaps(cropW: Int, cropH: Int, dstW: Int, dstH: Int, rot: Int) {
        if (cachedCropW == cropW && cachedCropH == cropH &&
            cachedMapOutW == dstW && cachedMapOutH == dstH && cachedMapRot == rot &&
            xMap != null && yMap != null
        ) {
            return
        }
        val srcAxisW = if (rot == 90 || rot == 270) cropH else cropW
        val srcAxisH = if (rot == 90 || rot == 270) cropW else cropH
        val xm = IntArray(dstW)
        val ym = IntArray(dstH)
        if (dstW <= 1) {
            xm[0] = 0
        } else {
            val maxSx = srcAxisW - 1
            for (dx in 0 until dstW) {
                xm[dx] = (dx * maxSx) / (dstW - 1)
            }
        }
        if (dstH <= 1) {
            ym[0] = 0
        } else {
            val maxSy = srcAxisH - 1
            for (dy in 0 until dstH) {
                ym[dy] = (dy * maxSy) / (dstH - 1)
            }
        }
        xMap = xm
        yMap = ym
        cachedCropW = cropW
        cachedCropH = cropH
        cachedMapOutW = dstW
        cachedMapOutH = dstH
        cachedMapRot = rot
    }

    private fun convertImageToArgb(image: Image): Boolean {
        val planes = image.planes
        if (planes.size < 3) return false

        val crop = image.cropRect
        val cropLeft = crop.left.coerceIn(0, max(0, image.width - 1))
        val cropTop = crop.top.coerceIn(0, max(0, image.height - 1))
        val cropW = (crop.right - crop.left).coerceIn(1, max(1, image.width - cropLeft))
        val cropH = (crop.bottom - crop.top).coerceIn(1, max(1, image.height - cropTop))

        val rot = videoRotation
        val dispW = if (rot == 90 || rot == 270) cropH else cropW
        val dispH = if (rot == 90 || rot == 270) cropW else cropH
        val maxDim = max(dispW, dispH).coerceAtLeast(1)
        val scale = min(1f, maxEdge.toFloat() / maxDim.toFloat())
        val dstW = ((dispW * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
        val dstH = ((dispH * scale).roundToInt() and 1.inv()).coerceAtLeast(2)

        outW = dstW
        outH = dstH
        ensureCoordinateMaps(cropW, cropH, dstW, dstH, rot)

        val (ya, yLen) = copyPlaneToArray(planes[0].buffer, yBytes)
        val (ua, uLen) = copyPlaneToArray(planes[1].buffer, uBytes)
        val (va, vLen) = copyPlaneToArray(planes[2].buffer, vBytes)
        yBytes = ya
        uBytes = ua
        vBytes = va
        if (yLen <= 0 || uLen <= 0 || vLen <= 0) return false

        val totalPx = dstW * dstH
        val out = argbOut?.takeIf { it.size == totalPx } ?: IntArray(totalPx).also { argbOut = it }

        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uRowStride = planes[1].rowStride
        val uPixelStride = planes[1].pixelStride
        val vRowStride = planes[2].rowStride
        val vPixelStride = planes[2].pixelStride

        val xm = xMap!!
        val ym = yMap!!
        val maxYIdx = yLen - 1
        val maxUIdx = uLen - 1
        val maxVIdx = vLen - 1
        val cropW1 = cropW - 1
        val cropH1 = cropH - 1
        val bt709 = isBt709
        val fullRange = isFullRange

        for (dy in 0 until dstH) {
            val rowOut = dy * dstW
            val my = ym[dy]
            for (dx in 0 until dstW) {
                val mx = xm[dx]
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = cropLeft + my
                        sy = cropTop + (cropH1 - mx)
                    }
                    180 -> {
                        sx = cropLeft + (cropW1 - mx)
                        sy = cropTop + (cropH1 - my)
                    }
                    270 -> {
                        sx = cropLeft + (cropW1 - my)
                        sy = cropTop + mx
                    }
                    else -> {
                        sx = cropLeft + mx
                        sy = cropTop + my
                    }
                }

                var yIdx = sy * yRowStride + sx * yPixelStride
                if (yIdx > maxYIdx) yIdx = maxYIdx
                val uvY = sy shr 1
                val uvX = sx shr 1
                var uIdx = uvY * uRowStride + uvX * uPixelStride
                var vIdx = uvY * vRowStride + uvX * vPixelStride
                if (uIdx > maxUIdx) uIdx = maxUIdx
                if (vIdx > maxVIdx) vIdx = maxVIdx

                val yRaw = ya[yIdx].toInt() and 0xFF
                val uRaw = (ua[uIdx].toInt() and 0xFF) - 128
                val vRaw = (va[vIdx].toInt() and 0xFF) - 128

                var r: Int
                var g: Int
                var b: Int
                if (fullRange) {
                    if (bt709) {
                        r = yRaw + ((403 * vRaw + 128) shr 8)
                        g = yRaw - ((48 * uRaw + 120 * vRaw + 128) shr 8)
                        b = yRaw + ((475 * uRaw + 128) shr 8)
                    } else {
                        r = yRaw + ((359 * vRaw + 128) shr 8)
                        g = yRaw - ((88 * uRaw + 183 * vRaw + 128) shr 8)
                        b = yRaw + ((454 * uRaw + 128) shr 8)
                    }
                } else {
                    val c = yRaw - 16
                    val c298 = if (c > 0) 298 * c else 0
                    if (bt709) {
                        r = (c298 + 459 * vRaw + 128) shr 8
                        g = (c298 - 55 * uRaw - 136 * vRaw + 128) shr 8
                        b = (c298 + 541 * uRaw + 128) shr 8
                    } else {
                        r = (c298 + 409 * vRaw + 128) shr 8
                        g = (c298 - 100 * uRaw - 208 * vRaw + 128) shr 8
                        b = (c298 + 516 * uRaw + 128) shr 8
                    }
                }

                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255
                out[rowOut + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return true
    }

    private fun applyColorFormat(format: MediaFormat, refW: Int, refH: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            isBt709 = if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT709
            } else {
                refW >= 720 || refH >= 720
            }
            isFullRange = if (format.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
            } else {
                false
            }
        } else {
            isBt709 = refW >= 720 || refH >= 720
            isFullRange = false
        }
    }

    private fun findSoftwareDecoderName(mime: String): String? {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrNull() ?: return null
        return infos.firstOrNull { info ->
            if (info.isEncoder) return@firstOrNull false
            if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) return@firstOrNull false
            val lower = info.name.lowercase()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isSoftwareOnly
            } else {
                lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains(".sw.")
            }
        }?.name
    }

    private fun initCodecOnThread(useSoftware: Boolean): Boolean {
        return try {
            val ext = MediaExtractor()
            ext.setDataSource(videoFile.absolutePath)
            var trackIdx = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val fmt = ext.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    trackIdx = i
                    trackFormat = fmt
                    break
                }
            }
            if (trackIdx < 0 || trackFormat == null) {
                ext.release()
                onLog?.invoke("SeqDecode init failed: no video track in ${videoFile.name}")
                return false
            }
            ext.selectTrack(trackIdx)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: run {
                ext.release()
                onLog?.invoke("SeqDecode init failed: missing MIME in ${videoFile.name}")
                return false
            }
            val rawW = if (trackFormat.containsKey(MediaFormat.KEY_WIDTH)) {
                trackFormat.getInteger(MediaFormat.KEY_WIDTH)
            } else 540
            val rawH = if (trackFormat.containsKey(MediaFormat.KEY_HEIGHT)) {
                trackFormat.getInteger(MediaFormat.KEY_HEIGHT)
            } else 960

            val rot = resolveVideoRotation(trackFormat)
            val dispW = if (rot == 90 || rot == 270) rawH else rawW
            val dispH = if (rot == 90 || rot == 270) rawW else rawH
            val maxDim = max(dispW, dispH).coerceAtLeast(1)
            val scale = min(1f, maxEdge.toFloat() / maxDim.toFloat())
            val targetW = ((dispW * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
            val targetH = ((dispH * scale).roundToInt() and 1.inv()).coerceAtLeast(2)

            val dec = if (useSoftware) {
                val swName = findSoftwareDecoderName(mime)
                if (swName == null) {
                    ext.release()
                    onLog?.invoke("SeqDecode SW decoder unavailable for MIME=$mime (${videoFile.name})")
                    return false
                }
                MediaCodec.createByCodecName(swName)
            } else {
                MediaCodec.createDecoderByType(mime)
            }

            extractor = ext
            videoTrackIndex = trackIdx
            activeMime = mime
            activeCodecName = dec.name
            rawTrackW = rawW
            rawTrackH = rawH
            videoRotation = rot
            outW = targetW
            outH = targetH
            codecHasFedData = false
            applyColorFormat(trackFormat, rawW, rawH)

            val configured = runCatching {
                trackFormat.setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
                dec.configure(trackFormat, null, null, 0)
                true
            }.getOrElse {
                val cleanExt = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
                val cleanFmt = cleanExt.getTrackFormat(trackIdx)
                cleanExt.release()
                dec.configure(cleanFmt, null, null, 0)
                true
            }
            if (!configured) {
                runCatching { dec.release() }
                return false
            }
            dec.start()
            codec = dec
            true
        } catch (err: Throwable) {
            onLog?.invoke("SeqDecode init error (sw=$useSoftware, ${videoFile.name}): ${err.message ?: err::class.java.simpleName}")
            false
        }
    }

    private fun resolveVideoRotation(format: MediaFormat): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && format.containsKey(MediaFormat.KEY_ROTATION)) {
            return ((format.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360
        }
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(videoFile.absolutePath)
            val r = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            ((r % 360) + 360) % 360
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun readWithFallbackRetriever(clamped: Float): Bitmap? {
        val r = synchronized(cacheLock) {
            if (isReleased) return null
            if (fallbackRetriever == null && videoFile.exists()) {
                fallbackRetriever = MediaMetadataRetriever().apply {
                    runCatching { setDataSource(videoFile.absolutePath) }
                }
            }
            fallbackRetriever
        } ?: return null

        val timeUs = (clamped * 1_000_000f).toLong()
        val raw = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, maxEdge, maxEdge)
            } else {
                r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        }.getOrNull() ?: runCatching {
            r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull() ?: return null

        val argb = if (raw.config != Bitmap.Config.ARGB_8888) {
            raw.copy(Bitmap.Config.ARGB_8888, false).also { raw.recycle() }
        } else {
            raw
        }

        val scaled = if (max(argb.width, argb.height) > maxEdge) {
            val scale = maxEdge.toFloat() / max(argb.width, argb.height).toFloat()
            val nw = (argb.width * scale).roundToInt().coerceAtLeast(2)
            val nh = (argb.height * scale).roundToInt().coerceAtLeast(2)
            Bitmap.createScaledBitmap(argb, nw, nh, true).also {
                if (it !== argb) argb.recycle()
            }
        } else {
            argb
        }

        synchronized(cacheLock) {
            val prev = lastBitmap
            lastBitmap = scaled.copy(Bitmap.Config.ARGB_8888, true)
            lastTimeSec = clamped
            if (prev != null && prev !== lastBitmap && !prev.isRecycled) {
                prev.recycle()
            }
        }
        return scaled
    }

    private fun releaseCodecOnThread() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { extractor?.release() }
        extractor = null
        codecHasFedData = false
        currentFramePtsUs = -1L
        inputEos = false
        outputEos = false
    }

    fun release() {
        isReleased = true
        val handler = decodeHandler
        if (handler != null && Thread.currentThread() !== decodeThread) {
            val latch = CountDownLatch(1)
            val posted = handler.post {
                releaseCodecOnThread()
                latch.countDown()
            }
            if (posted) {
                runCatching { latch.await(500L, TimeUnit.MILLISECONDS) }
            }
        } else {
            releaseCodecOnThread()
        }

        synchronized(cacheLock) {
            runCatching { decodeThread?.quitSafely() }
            decodeThread = null
            decodeHandler = null
            runCatching { fallbackRetriever?.release() }
            fallbackRetriever = null
            yBytes = null
            uBytes = null
            vBytes = null
            argbOut = null
            xMap = null
            yMap = null
            if (lastBitmap?.isRecycled == false) {
                lastBitmap?.recycle()
            }
            lastBitmap = null
        }
    }

    companion object {
        private const val MAX_CONSECUTIVE_HW_FAILURES = 3
        private const val MAX_CONSECUTIVE_SW_FAILURES = 3
    }
}