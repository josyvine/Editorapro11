package com.vineyard.editoraPRO.app.domain.media

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * True sequential hardware video frame decoder backed by MediaExtractor + MediaCodec + offscreen EGL14/GLES OES.
 * Seeks once to the start keyframe and steps forward frame-by-frame (~3-8 ms/frame) without re-decoding
 * whole GOPs per frame, eliminating the multi-minute/hour export stalls on long 1080p clips and minimized apps.
 * Automatically falls back to MediaMetadataRetriever if a device codec fails initialization.
 */
class SequentialVideoFrameReader(
    private val videoFile: File,
    private val durationSec: Float,
    private val maxEdge: Int = 1080,
    private val onLog: ((String) -> Unit)? = null
) {
    private val cacheLock = Any()
    private val frameSync = Object()

    @Volatile
    private var isReleased: Boolean = false

    @Volatile
    private var codecUnavailable: Boolean = false

    @Volatile
    private var frameAvailable: Boolean = false

    private var consecutiveHwFailures: Int = 0
    private var lastTimeSec: Float = -1f
    private var lastBitmap: Bitmap? = null

    // Dedicated threads for thread-affine EGLContext + MediaCodec and SurfaceTexture callback
    private var decodeThread: HandlerThread? = null
    private var decodeHandler: Handler? = null
    private var callbackThread: HandlerThread? = null
    private var callbackHandler: Handler? = null

    // Hardware sequential decoder state (accessed strictly on decodeThread)
    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var videoTrackIndex: Int = -1
    private var outW: Int = 0
    private var outH: Int = 0
    private var videoRotation: Int = 0
    private var currentFramePtsUs: Long = -1L
    private var inputEos: Boolean = false
    private var outputEos: Boolean = false

    // Offscreen EGL14 + OES SurfaceTexture state (accessed strictly on decodeThread)
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var oesTexId: Int = 0
    private var glProgram: Int = 0
    private var aPosLoc: Int = -1
    private var aTexLoc: Int = -1
    private var uStMatrixLoc: Int = -1
    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private var vertexBuf: FloatBuffer? = null
    private var texCoordBuf: FloatBuffer? = null
    private var readbackBuffer: ByteBuffer? = null
    private val stMatrix = FloatArray(16)

    // Fallback retriever (used only if hardware MediaCodec initialization fails or repeatedly fails)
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
            val hwBmp = readWithHardwareCodec(targetUs, clamped)
            if (hwBmp != null) {
                return hwBmp
            }
        }

        return readWithFallbackRetriever(clamped)
    }

    private fun recordHwFailure(reason: String, forceDisable: Boolean = false) {
        if (forceDisable) {
            codecUnavailable = true
            onLog?.invoke("SeqDecode disabled permanently (${videoFile.name}): $reason — using MediaMetadataRetriever fallback.")
            return
        }
        consecutiveHwFailures++
        if (consecutiveHwFailures >= MAX_CONSECUTIVE_HW_FAILURES) {
            codecUnavailable = true
            onLog?.invoke("SeqDecode disabled after $consecutiveHwFailures consecutive failures (${videoFile.name}): $reason — using MediaMetadataRetriever fallback.")
        } else {
            onLog?.invoke("SeqDecode transient retry $consecutiveHwFailures/$MAX_CONSECUTIVE_HW_FAILURES (${videoFile.name}): $reason")
        }
    }

    private fun storeLastBitmapFromBuffer(buf: ByteBuffer, clampedSec: Float, w: Int, h: Int) {
        synchronized(cacheLock) {
            var reusable = lastBitmap
            if (reusable == null || reusable.isRecycled || !reusable.isMutable || reusable.width != w || reusable.height != h) {
                if (reusable != null && !reusable.isRecycled) reusable.recycle()
                reusable = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                lastBitmap = reusable
            }
            buf.rewind()
            reusable.copyPixelsFromBuffer(buf)
            lastTimeSec = clampedSec
        }
    }

    private fun readWithHardwareCodec(targetUs: Long, clampedSec: Float): Bitmap? {
        val handler = ensureDecodeThreads() ?: return null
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
                recordHwFailure("exception: ${err.message ?: err::class.java.simpleName}")
                releaseCodecAndEglOnThread()
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return null
        val completed = runCatching { latch.await(10L, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!completed) {
            recordHwFailure("decode latch timeout (>10s)")
            return null
        }
        return resultRef.get()
    }

    private fun ensureDecodeThreads(): Handler? {
        synchronized(cacheLock) {
            if (isReleased) return null
            if (decodeHandler != null && callbackHandler != null) return decodeHandler
            val cbThread = HandlerThread("Editora-STCallback", Process.THREAD_PRIORITY_DEFAULT).apply {
                isDaemon = true
                start()
            }
            val decThread = HandlerThread("Editora-SeqDecode", Process.THREAD_PRIORITY_DEFAULT).apply {
                isDaemon = true
                start()
            }
            callbackThread = cbThread
            callbackHandler = Handler(cbThread.looper)
            decodeThread = decThread
            decodeHandler = Handler(decThread.looper)
            return decodeHandler
        }
    }

    private fun decodeFrameOnThread(targetUs: Long, clampedSec: Float): Bitmap? {
        if (isReleased) return null
        if (codec == null && !initCodecAndEglOnThread()) {
            recordHwFailure("codec/EGL init failed", forceDisable = true)
            releaseCodecAndEglOnThread()
            return null
        }

        val ext = extractor ?: return null
        val dec = codec ?: return null

        // Seek only on first access, backward jump, or forward jump > 1.5s
        val needSeek = currentFramePtsUs < 0L ||
            targetUs < currentFramePtsUs - 50_000L ||
            (targetUs - currentFramePtsUs) > 1_500_000L

        if (needSeek) {
            runCatching { dec.flush() }.onFailure { err ->
                recordHwFailure("flush failed: ${err.message}")
                releaseCodecAndEglOnThread()
                return null
            }
            ext.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            inputEos = false
            outputEos = false
            currentFramePtsUs = -1L
            synchronized(frameSync) {
                frameAvailable = false
            }
        }

        val toleranceUs = 16_000L
        val info = MediaCodec.BufferInfo()
        var renderedThisCall = false
        val decodeStartMs = SystemClock.elapsedRealtime()
        val deadlineMs = if (needSeek) 8000L else 6000L

        while (!isReleased && currentFramePtsUs < targetUs - toleranceUs && !outputEos) {
            if (SystemClock.elapsedRealtime() - decodeStartMs > deadlineMs) {
                recordHwFailure("decode deadline exceeded (${deadlineMs}ms, needSeek=$needSeek)")
                releaseCodecAndEglOnThread()
                return null
            }

            // Feed up to 4 queued packets non-blockingly so the hardware decoder stays saturated
            if (!inputEos) {
                for (feed in 0 until 4) {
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
                        dec.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                        ext.advance()
                    }
                }
            }

            // Drain decoded frames; on Surface output buffers, BufferInfo.size is often 0 on Android hardware decoders
            var outIdx = dec.dequeueOutputBuffer(info, 2_000L)
            while (outIdx >= 0 && !isReleased) {
                val ptsUs = info.presentationTimeUs
                val isCodecConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val isEosFlag = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                if (isEosFlag) {
                    outputEos = true
                }

                if (isCodecConfig || (isEosFlag && info.size == 0 && currentFramePtsUs >= 0L)) {
                    dec.releaseOutputBuffer(outIdx, false)
                } else {
                    val shouldRender = (ptsUs >= targetUs - toleranceUs) || isEosFlag
                    if (shouldRender) {
                        synchronized(frameSync) {
                            frameAvailable = false
                        }
                        dec.releaseOutputBuffer(outIdx, true)
                        if (!awaitAndDrawSurfaceToBuffer()) {
                            recordHwFailure("SurfaceTexture wait timed out (>1500ms)")
                            releaseCodecAndEglOnThread()
                            return null
                        }
                        currentFramePtsUs = ptsUs
                        renderedThisCall = true
                        break
                    } else {
                        // Skip GL render & readback on intermediate catch-up frames
                        dec.releaseOutputBuffer(outIdx, false)
                        if (ptsUs > currentFramePtsUs) {
                            currentFramePtsUs = ptsUs
                        }
                    }
                }

                if (currentFramePtsUs >= targetUs - toleranceUs || outputEos) break
                outIdx = dec.dequeueOutputBuffer(info, 0L)
            }
        }

        if (isReleased) return null

        if (renderedThisCall) {
            val buf = readbackBuffer ?: return null
            buf.rewind()
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buf)
            storeLastBitmapFromBuffer(buf, clampedSec, outW, outH)
            consecutiveHwFailures = 0
            return bmp
        }

        // Reuse already rendered frame when stepping on same source cadence (e.g., 24fps source exported at 30fps)
        synchronized(cacheLock) {
            val prev = lastBitmap
            if (prev != null && !prev.isRecycled && currentFramePtsUs >= 0L) {
                lastTimeSec = clampedSec
                consecutiveHwFailures = 0
                return prev.copy(Bitmap.Config.ARGB_8888, true)
            }
        }

        recordHwFailure("no frame rendered for targetUs=$targetUs")
        releaseCodecAndEglOnThread()
        return null
    }

    private fun awaitAndDrawSurfaceToBuffer(): Boolean {
        val st = surfaceTexture ?: return false
        synchronized(frameSync) {
            var waited = 0L
            while (!frameAvailable && !isReleased && waited < 1500L) {
                val start = System.nanoTime()
                runCatching { frameSync.wait(1500L - waited) }
                waited += max(1L, (System.nanoTime() - start) / 1_000_000L)
            }
            if (!frameAvailable || isReleased) return false
            frameAvailable = false
        }

        st.updateTexImage()
        st.getTransformMatrix(stMatrix)

        GLES20.glViewport(0, 0, outW, outH)
        GLES20.glUseProgram(glProgram)

        val vBuf = vertexBuf ?: return false
        val tBuf = texCoordBuf ?: return false
        vBuf.position(0)
        tBuf.position(0)

        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, vBuf)

        GLES20.glEnableVertexAttribArray(aTexLoc)
        GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, tBuf)

        GLES20.glUniformMatrix4fv(uStMatrixLoc, 1, false, stMatrix, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosLoc)
        GLES20.glDisableVertexAttribArray(aTexLoc)

        val buf = readbackBuffer ?: return false
        buf.rewind()
        GLES20.glReadPixels(0, 0, outW, outH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        return true
    }

    private fun initCodecAndEglOnThread(): Boolean {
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

            extractor = ext
            videoTrackIndex = trackIdx
            videoRotation = rot
            outW = targetW
            outH = targetH

            if (!initOffscreenEglOnThread(targetW, targetH, rot)) {
                onLog?.invoke("SeqDecode EGL init failed for ${videoFile.name} (${targetW}x${targetH})")
                return false
            }

            val dec = MediaCodec.createDecoderByType(mime)
            dec.configure(trackFormat, decoderSurface, null, 0)
            dec.start()
            codec = dec
            true
        } catch (err: Throwable) {
            onLog?.invoke("SeqDecode init error (${videoFile.name}): ${err.message ?: err::class.java.simpleName}")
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

    private fun initOffscreenEglOnThread(w: Int, h: Int, rot: Int): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            return false
        }
        val cfg = configs[0] ?: return false

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) return false

        val surfAttribs = intArrayOf(
            EGL14.EGL_WIDTH, w,
            EGL14.EGL_HEIGHT, h,
            EGL14.EGL_NONE
        )
        val surf = EGL14.eglCreatePbufferSurface(display, cfg, surfAttribs, 0)
        if (surf == null || surf == EGL14.EGL_NO_SURFACE) return false

        if (!EGL14.eglMakeCurrent(display, surf, surf, ctx)) return false

        eglDisplay = display
        eglContext = ctx
        eglSurface = surf

        GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        oesTexId = texIds[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener({
            synchronized(frameSync) {
                frameAvailable = true
                frameSync.notifyAll()
            }
        }, callbackHandler)
        surfaceTexture = st
        decoderSurface = Surface(st)

        val prog = buildOesProgram()
        if (prog == 0) return false
        glProgram = prog
        aPosLoc = GLES20.glGetAttribLocation(prog, "aPosition")
        aTexLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
        uStMatrixLoc = GLES20.glGetUniformLocation(prog, "uSTMatrix")

        // Triangle strip vertices (BL, BR, TL, TR in GL space -> corresponds to Bitmap TL, TR, BL, BR after glReadPixels)
        val verts = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )
        vertexBuf = ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(verts); position(0) }

        val uvs = when (rot) {
            90 -> floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f)
            180 -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 1f, 0f, 1f)
            270 -> floatArrayOf(1f, 1f, 1f, 0f, 0f, 1f, 0f, 0f)
            else -> floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
        }
        texCoordBuf = ByteBuffer.allocateDirect(uvs.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(uvs); position(0) }

        readbackBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN)
        return true
    }

    private fun buildOesProgram(): Int {
        val vsSrc = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uSTMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uSTMatrix * aTexCoord).xy;
            }
        """.trimIndent()

        val fsSrc = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) return 0

        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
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

    private fun releaseCodecAndEglOnThread() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { extractor?.release() }
        extractor = null
        runCatching { decoderSurface?.release() }
        decoderSurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (glProgram != 0) {
                runCatching { GLES20.glDeleteProgram(glProgram) }
                glProgram = 0
            }
            if (oesTexId != 0) {
                runCatching { GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0) }
                oesTexId = 0
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        readbackBuffer = null
        vertexBuf = null
        texCoordBuf = null
        currentFramePtsUs = -1L
    }

    fun release() {
        isReleased = true
        synchronized(frameSync) {
            frameSync.notifyAll()
        }
        val handler = decodeHandler
        if (handler != null && Thread.currentThread() !== decodeThread) {
            val latch = CountDownLatch(1)
            val posted = handler.post {
                releaseCodecAndEglOnThread()
                latch.countDown()
            }
            if (posted) {
                runCatching { latch.await(500L, TimeUnit.MILLISECONDS) }
            }
        } else {
            releaseCodecAndEglOnThread()
        }

        synchronized(cacheLock) {
            runCatching { decodeThread?.quitSafely() }
            decodeThread = null
            decodeHandler = null
            runCatching { callbackThread?.quitSafely() }
            callbackThread = null
            callbackHandler = null
            runCatching { fallbackRetriever?.release() }
            fallbackRetriever = null
            if (lastBitmap?.isRecycled == false) {
                lastBitmap?.recycle()
            }
            lastBitmap = null
        }
    }

    companion object {
        private const val MAX_CONSECUTIVE_HW_FAILURES = 3
    }
}