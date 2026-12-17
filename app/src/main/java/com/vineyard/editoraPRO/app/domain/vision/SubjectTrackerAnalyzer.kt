package com.vineyard.editoraPRO.app.domain.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import com.vineyard.editoraPRO.app.data.model.ClipAsset
import com.vineyard.editoraPRO.app.data.model.ClipTrackingReport
import com.vineyard.editoraPRO.app.data.model.TrackedObjectKeyframe
import com.vineyard.editoraPRO.app.data.model.TrackedObjectTrack
import com.vineyard.editoraPRO.app.data.model.TrackedShotSegment
import com.vineyard.editoraPRO.app.data.model.TrackingExportFormatter
import com.vineyard.editoraPRO.app.domain.media.FrameExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure on-device, zero-click object & motion tracking analyzer.
 * Combines shot-cut detection, EfficientDet-Lite0, MediaPipe person fallback,
 * intra-shot RGB patch SAD tracking, and targeted zero-click EdgeSAM verification
 * without modifying Step 3 tap-to-fix-mask logic.
 */
class SubjectTrackerAnalyzer(
    @Suppress("unused") private val context: Context,
    private val smartSegmenter: SmartSegmenter,
    private val onLog: (String) -> Unit = {}
) {

    private data class SampleFrame(
        val index: Int,
        val t: Double,
        val shotId: Int,
        val rgb36x64: ByteArray,
        val detections: List<RawDetection>
    )

    private data class RawDetection(
        val label: String,
        val cx: Float,
        val cy: Float,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val score: Float,
        val source: String
    )

    private data class TrackAnchor(
        val sampleIndex: Int,
        val det: RawDetection
    )

    private data class ShotTrackChain(
        var label: String,
        val anchors: MutableList<TrackAnchor>
    )

    suspend fun analyzeClipAsset(
        clip: ClipAsset,
        clipIndex: Int,
        targetAspectW: Int = 9,
        targetAspectH: Int = 16,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): ClipTrackingReport = withContext(Dispatchers.Default) {
        if (clip.isImage) {
            onProgress(0.25f, "Scanning image objects...")
            val rawBmp = FrameExtractor.decodeImageBitmap(clip.localFile, 480)
            val (alignW, alignH) = computeAlignedSize(targetAspectW, targetAspectH, 480)
            val alignedBmp = createCoverAlignedBitmap(rawBmp, alignW, alignH)
            if (alignedBmp !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()

            val dets = try {
                detectOnAlignedFrame(
                    alignedBmp = alignedBmp,
                    allowMediaPipeFallback = true,
                    allowZeroClickSamFallback = true,
                    isImage = true
                )
            } finally {
                if (!alignedBmp.isRecycled) alignedBmp.recycle()
            }

            val tracks = dets.take(3).mapIndexed { idx, d ->
                val kf = TrackedObjectKeyframe(
                    t = 0.0,
                    shotId = 0,
                    cx = d.cx,
                    cy = d.cy,
                    x = d.x,
                    y = d.y,
                    w = d.w,
                    h = d.h,
                    gridCell = TrackingExportFormatter.gridCellFor(d.cx, d.cy),
                    score = d.score,
                    source = d.source
                )
                TrackedObjectTrack(
                    trackId = idx,
                    label = d.label,
                    avgScore = d.score,
                    coveragePct = 100,
                    keyframes = listOf(kf)
                )
            }
            val dur = clip.durationSec.toDouble().coerceAtLeast(1.0)
            val summary = buildSummaryLine(tracks, shotsCount = 1, totalSamples = 1)
            onProgress(1f, summary)

            ClipTrackingReport(
                clipIndex = clipIndex,
                sourceRole = "user_image",
                clipName = clip.name,
                width = clip.width,
                height = clip.height,
                durationSec = dur,
                targetAspectW = max(1, targetAspectW),
                targetAspectH = max(1, targetAspectH),
                shots = listOf(TrackedShotSegment(0, 0.0, dur)),
                tracks = tracks,
                summaryLine = summary
            )
        } else {
            analyzeVideoFile(
                videoFile = clip.localFile,
                clipIndex = clipIndex,
                sourceRole = "user_video",
                clipName = clip.name,
                durationSec = clip.durationSec,
                width = clip.width,
                height = clip.height,
                existingSceneCutsSec = emptyList(),
                targetAspectW = targetAspectW,
                targetAspectH = targetAspectH,
                onProgress = onProgress
            )
        }
    }

    suspend fun analyzeVideoFile(
        videoFile: File,
        clipIndex: Int,
        sourceRole: String,
        clipName: String,
        durationSec: Float,
        width: Int,
        height: Int,
        existingSceneCutsSec: List<Double> = emptyList(),
        targetAspectW: Int = 9,
        targetAspectH: Int = 16,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): ClipTrackingReport = withContext(Dispatchers.Default) {
        val meta = if (durationSec <= 0.1f || width <= 0 || height <= 0) {
            FrameExtractor.probeVideoMetadata(videoFile)
        } else {
            null
        }
        val safeDur = (meta?.durationSec ?: durationSec).coerceAtLeast(0.2f)
        val srcW = meta?.width ?: width
        val srcH = meta?.height ?: height
        val (alignW, alignH) = computeAlignedSize(targetAspectW, targetAspectH, 480)

        val sampleTimes = buildSampleTimestamps(safeDur.toDouble(), existingSceneCutsSec)
        val samples = ArrayList<SampleFrame>(sampleTimes.size)
        val sortedCuts = existingSceneCutsSec.filter { it > 0.12 && it < safeDur - 0.12 }.sorted()

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)

            var prevRgb: ByteArray? = null
            var curShotId = 0
            var nextCutIdx = 0

            // Pass 1: Extract frames, assign shotId via cuts/MAD, and run zero-click detection
            for ((idx, tSec) in sampleTimes.withIndex()) {
                currentCoroutineContext().ensureActive()
                val frac = (idx.toFloat() / sampleTimes.size.coerceAtLeast(1).toFloat()) * 0.72f
                onProgress(0.05f + frac, "Detecting objects ${idx + 1}/${sampleTimes.size} (${String.format(Locale.US, "%.1fs", tSec)})...")

                val rawBmp = FrameExtractor.extractVideoFrame(
                    retriever = retriever,
                    durationSec = safeDur,
                    timeSec = tSec.toFloat(),
                    maxEdge = 480,
                    exact = false
                ) ?: continue
                val alignedBmp = createCoverAlignedBitmap(rawBmp, alignW, alignH)
                if (alignedBmp !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()

                val rgb = extractCompactRgb(alignedBmp)
                val dets = try {
                    detectOnAlignedFrame(
                        alignedBmp = alignedBmp,
                        allowMediaPipeFallback = true,
                        allowZeroClickSamFallback = false,
                        isImage = false
                    )
                } finally {
                    if (!alignedBmp.isRecycled) alignedBmp.recycle()
                }

                if (sortedCuts.isNotEmpty()) {
                    while (nextCutIdx < sortedCuts.size && tSec >= sortedCuts[nextCutIdx]) {
                        curShotId++
                        nextCutIdx++
                    }
                } else if (prevRgb != null && computeMad(prevRgb, rgb) > 34f) {
                    curShotId++
                }
                prevRgb = rgb

                samples.add(
                    SampleFrame(
                        index = samples.size,
                        t = tSec,
                        shotId = curShotId,
                        rgb36x64 = rgb,
                        detections = dets
                    )
                )
            }

            if (samples.isEmpty()) {
                val emptySummary = "No frames decoded (0 tracks)"
                return@withContext ClipTrackingReport(
                    clipIndex = clipIndex,
                    sourceRole = sourceRole,
                    clipName = clipName,
                    width = srcW,
                    height = srcH,
                    durationSec = safeDur.toDouble(),
                    targetAspectW = max(1, targetAspectW),
                    targetAspectH = max(1, targetAspectH),
                    shots = emptyList(),
                    tracks = emptyList(),
                    summaryLine = emptySummary
                )
            }

            // Pass 2: Build shot segments & group sample indices per shot
            val byShot = samples.groupBy { it.shotId }.toSortedMap()
            val shots = byShot.entries.mapIndexed { pos, (sid, list) ->
                val start = if (pos == 0) 0.0 else list.first().t
                val end = if (pos == byShot.size - 1) safeDur.toDouble() else byShot[byShot.keys.elementAt(pos + 1)]!!.first().t
                TrackedShotSegment(shotId = sid, startSec = start, endSec = max(start, end))
            }

            onProgress(0.80f, "Linking & stabilizing intra-shot motion tracks...")

            // Pass 3: For each shot, link detections into continuous chains; if an entire shot missed EfficientDet,
            // run targeted zero-click EdgeSAM recovery on its mid-frame (capped at 4 empty shots max for speed).
            val perShotBestTracks = mutableMapOf<Int, List<Pair<String, Map<Int, RawDetection>>>>()
            var emptyShotSamUsed = 0

            for ((sid, shotSamples) in byShot) {
                currentCoroutineContext().ensureActive()
                val chains = linkDetectionsInShot(shotSamples)

                if (chains.isEmpty() && emptyShotSamUsed < 4) {
                    emptyShotSamUsed++
                    val midSample = shotSamples[shotSamples.size / 2]
                    val recovered = recoverEmptyShotViaZeroClickSam(
                        retriever = retriever,
                        safeDur = safeDur,
                        alignW = alignW,
                        alignH = alignH,
                        midSample = midSample,
                        shotSamples = shotSamples
                    )
                    if (recovered != null) {
                        chains.add(ShotTrackChain(recovered.label, mutableListOf(TrackAnchor(midSample.index, recovered))))
                    }
                }

                // Bridge gaps inside each chain using bidirectional SAD patch tracking + interpolation
                val resolvedChains = chains.take(3).map { chain ->
                    val filled = fillChainGapsInShot(chain, shotSamples)
                    chain.label to filled
                }
                perShotBestTracks[sid] = resolvedChains
            }

            onProgress(0.94f, "Compacting tracking coordinates...")

            // Pass 4: Consolidate shot tracks into unified timeline tracks (primary subject = trackId 0, secondary if present)
            val consolidatedTracks = consolidateAcrossShots(samples, perShotBestTracks)
            val summary = buildSummaryLine(consolidatedTracks, shots.size, samples.size)
            onProgress(1f, summary)
            onLog("SubjectTrackerAnalyzer [$clipName] → $summary")

            ClipTrackingReport(
                clipIndex = clipIndex,
                sourceRole = sourceRole,
                clipName = clipName,
                width = srcW,
                height = srcH,
                durationSec = safeDur.toDouble(),
                targetAspectW = max(1, targetAspectW),
                targetAspectH = max(1, targetAspectH),
                shots = shots,
                tracks = consolidatedTracks,
                summaryLine = summary
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun buildSampleTimestamps(durationSec: Double, existingCuts: List<Double>): List<Double> {
        val safeDur = durationSec.coerceAtLeast(0.2)
        val baseCount = 42
        val step = max(0.45, safeDur / baseCount.toDouble())
        val times = mutableListOf<Double>()
        var t = 0.0
        while (t < safeDur - 0.04) {
            times.add(t)
            t += step
        }
        times.add((safeDur - 0.03).coerceAtLeast(0.0))

        // Add immediate post-cut frames (+0.08s) when reference cuts are already known (capped <= 52 total)
        for (cut in existingCuts) {
            if (times.size >= 52) break
            val probe = (cut + 0.08).coerceIn(0.0, safeDur - 0.03)
            if (times.none { abs(it - probe) < 0.20 }) {
                times.add(probe)
            }
        }
        return times.sorted()
    }

    private suspend fun detectOnAlignedFrame(
        alignedBmp: Bitmap,
        allowMediaPipeFallback: Boolean,
        allowZeroClickSamFallback: Boolean,
        isImage: Boolean = false
    ): List<RawDetection> {
        val boxes = smartSegmenter.detectBoxes(alignedBmp)
        val filtered = boxes.mapNotNull { b ->
            if (b.score < 0.18f || b.box.size < 4) return@mapNotNull null
            val bx = b.box[0]
            val by = b.box[1]
            val bw = b.box[2]
            val bh = b.box[3]
            if (bw > 0.985f && bh > 0.985f) return@mapNotNull null
            val x = bx.coerceIn(0f, 0.98f)
            val y = by.coerceIn(0f, 0.98f)
            val w = bw.coerceIn(0.03f, 1f - x)
            val h = bh.coerceIn(0.03f, 1f - y)
            RawDetection(
                label = b.label.ifBlank { "subject" }.lowercase(Locale.US),
                cx = (x + w * 0.5f).coerceIn(0.01f, 0.99f),
                cy = (y + h * 0.5f).coerceIn(0.01f, 0.99f),
                x = x,
                y = y,
                w = w,
                h = h,
                score = b.score,
                source = "det"
            )
        }.sortedByDescending { scoreBoxProminence(it) }

        if (filtered.isNotEmpty()) {
            return filtered.take(4)
        }

        if (allowMediaPipeFallback) {
            val mpMask = smartSegmenter.getMediaPipeMask(alignedBmp, 96, 96)
            val mpBox = extractBoundingBoxFromMask(mpMask.data, mpMask.width, mpMask.height, threshold = 0.50f)
            if (mpBox != null) {
                return listOf(
                    RawDetection(
                        label = "person",
                        cx = mpBox[0],
                        cy = mpBox[1],
                        x = mpBox[2],
                        y = mpBox[3],
                        w = mpBox[4],
                        h = mpBox[5],
                        score = 0.65f,
                        source = "mp"
                    )
                )
            }
        }

        if (allowZeroClickSamFallback) {
            val samMask = smartSegmenter.getSamMask(
                source = alignedBmp,
                outW = 96,
                outH = 96,
                promptOpts = SamPromptOptions(),
                isImage = isImage
            )
            val samBox = extractBoundingBoxFromMask(samMask.data, samMask.width, samMask.height, threshold = 0.50f)
            if (samBox != null) {
                return listOf(
                    RawDetection(
                        label = "subject",
                        cx = samBox[0],
                        cy = samBox[1],
                        x = samBox[2],
                        y = samBox[3],
                        w = samBox[4],
                        h = samBox[5],
                        score = 0.55f,
                        source = "sam"
                    )
                )
            }
        }
        return emptyList()
    }

    private suspend fun recoverEmptyShotViaZeroClickSam(
        retriever: MediaMetadataRetriever,
        safeDur: Float,
        alignW: Int,
        alignH: Int,
        midSample: SampleFrame,
        shotSamples: List<SampleFrame>
    ): RawDetection? {
        val candPoint = estimateSalientSubjectPoint(midSample.rgb36x64, shotSamples)
        val rawBmp = FrameExtractor.extractVideoFrame(
            retriever = retriever,
            durationSec = safeDur,
            timeSec = midSample.t.toFloat(),
            maxEdge = 480,
            exact = false
        ) ?: return null
        val alignedBmp = createCoverAlignedBitmap(rawBmp, alignW, alignH)
        if (alignedBmp !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()

        return try {
            val prompt = if (candPoint != null) {
                SamPromptOptions(points = listOf(SamPointPrompt(candPoint.first, candPoint.second, label = 1)))
            } else {
                SamPromptOptions()
            }
            val mask = smartSegmenter.getSamMask(
                source = alignedBmp,
                outW = 96,
                outH = 96,
                promptOpts = prompt,
                tSec = midSample.t.toFloat(),
                isImage = false
            )
            val box = extractBoundingBoxFromMask(mask.data, mask.width, mask.height, threshold = 0.50f) ?: return null
            RawDetection(
                label = "subject",
                cx = box[0],
                cy = box[1],
                x = box[2],
                y = box[3],
                w = box[4],
                h = box[5],
                score = 0.52f,
                source = "sam"
            )
        } finally {
            if (!alignedBmp.isRecycled) alignedBmp.recycle()
        }
    }

    private fun estimateSalientSubjectPoint(
        rgb: ByteArray,
        shotSamples: List<SampleFrame>
    ): Pair<Float, Float>? {
        val scores = FloatArray(TRK_W * TRK_H)
        // Prefer pixels showing intra-shot motion OR compact bright/contrast foreground features
        val hasNeighbor = shotSamples.size > 1
        val refOther = if (hasNeighbor) shotSamples.firstOrNull { it.index != shotSamples[shotSamples.size / 2].index }?.rgb36x64 else null

        for (y in 2 until TRK_H - 2) {
            for (x in 2 until TRK_W - 2) {
                val i = (y * TRK_W + x) * 3
                val r = rgb[i].toInt() and 0xFF
                val g = rgb[i + 1].toInt() and 0xFF
                val b = rgb[i + 2].toInt() and 0xFF
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val chroma = (max(r, max(g, b)) - min(r, min(g, b))).toFloat()

                var localScore = 0f
                if (refOther != null) {
                    val dr = abs(r - (refOther[i].toInt() and 0xFF))
                    val dg = abs(g - (refOther[i + 1].toInt() and 0xFF))
                    val db = abs(b - (refOther[i + 2].toInt() and 0xFF))
                    localScore += ((dr + dg + db) / (3f * 255f)) * 1.4f
                }
                if (lum > 140f && chroma < 46f) {
                    localScore += 0.35f
                }
                // Center prior
                val dx = (x + 0.5f) / TRK_W - 0.5f
                val dy = (y + 0.5f) / TRK_H - 0.5f
                val centerW = (1.15f - hypot(dx, dy)).coerceIn(0.4f, 1.15f)
                scores[y * TRK_W + x] = localScore * centerW
            }
        }

        var bestS = 0.15f
        var bx = -1
        var by = -1
        for (y in 3 until TRK_H - 3) {
            for (x in 3 until TRK_W - 3) {
                var sum = 0f
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        sum += scores[(y + dy) * TRK_W + (x + dx)]
                    }
                }
                if (sum > bestS) {
                    bestS = sum
                    bx = x
                    by = y
                }
            }
        }
        return if (bx >= 0) {
            ((bx + 0.5f) / TRK_W).coerceIn(0.05f, 0.95f) to ((by + 0.5f) / TRK_H).coerceIn(0.05f, 0.95f)
        } else {
            null
        }
    }

    private fun extractBoundingBoxFromMask(
        mask: FloatArray,
        w: Int,
        h: Int,
        threshold: Float
    ): FloatArray? {
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        var hits = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (mask[y * w + x] >= threshold) {
                    hits++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        val areaFrac = hits.toFloat() / (w * h).toFloat()
        if (areaFrac < 0.012f || areaFrac > 0.95f || maxX <= minX || maxY <= minY) return null

        val nx = (minX.toFloat() / w).coerceIn(0f, 0.96f)
        val ny = (minY.toFloat() / h).coerceIn(0f, 0.96f)
        val nw = ((maxX - minX + 1).toFloat() / w).coerceIn(0.04f, 1f - nx)
        val nh = ((maxY - minY + 1).toFloat() / h).coerceIn(0.04f, 1f - ny)
        val cx = (nx + nw * 0.5f).coerceIn(0.02f, 0.98f)
        val cy = (ny + nh * 0.5f).coerceIn(0.02f, 0.98f)
        return floatArrayOf(cx, cy, nx, ny, nw, nh)
    }

    private fun linkDetectionsInShot(shotSamples: List<SampleFrame>): MutableList<ShotTrackChain> {
        val chains = mutableListOf<ShotTrackChain>()
        for (sample in shotSamples) {
            val unused = sample.detections.toMutableList()
            // Match detections to existing active chains by spatial proximity & label group
            for (chain in chains) {
                val lastAnchor = chain.anchors.lastOrNull() ?: continue
                val stepGap = sample.index - lastAnchor.sampleIndex
                if (stepGap > 6) continue

                var bestIdx = -1
                var bestMatch = 0f
                for (i in unused.indices) {
                    val cand = unused[i]
                    if (!areLabelsCompatible(chain.label, cand.label)) continue
                    val dist = hypot(cand.cx - lastAnchor.det.cx, cand.cy - lastAnchor.det.cy)
                    val maxDist = 0.24f + stepGap * 0.05f
                    if (dist > maxDist) continue
                    val iou = boxIoU(lastAnchor.det, cand)
                    val matchScore = (1f - dist) + iou * 0.8f + cand.score * 0.35f
                    if (matchScore > bestMatch) {
                        bestMatch = matchScore
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0) {
                    val picked = unused.removeAt(bestIdx)
                    chain.anchors.add(TrackAnchor(sample.index, picked))
                    // Upgrade generic label if a stronger specific COCO label was found
                    if (chain.label == "subject" && picked.label != "subject") {
                        chain.label = picked.label
                    }
                }
            }
            // Start new chains for remaining prominent detections
            for (rem in unused) {
                if (chains.size >= 5) break
                chains.add(ShotTrackChain(rem.label, mutableListOf(TrackAnchor(sample.index, rem))))
            }
        }

        // Choose dominant label for each chain (excluding generic "subject" if a real COCO label exists)
        chains.forEach { ch ->
            val labelCounts = ch.anchors.groupingBy { it.det.label }.eachCount()
            val bestLbl = labelCounts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.key != "subject" }.thenByDescending { it.value })
                .firstOrNull()?.key
            if (!bestLbl.isNullOrBlank()) ch.label = bestLbl
        }

        // Rank chains by prominence & coverage within the shot
        return chains.sortedByDescending { ch ->
            val avgScore = ch.anchors.map { it.det.score }.average().toFloat()
            val avgArea = ch.anchors.map { it.det.w * it.det.h }.average().toFloat()
            ch.anchors.size * (0.6f + avgScore + min(0.5f, avgArea))
        }.toMutableList()
    }

    private fun fillChainGapsInShot(
        chain: ShotTrackChain,
        shotSamples: List<SampleFrame>
    ): Map<Int, RawDetection> {
        val result = mutableMapOf<Int, RawDetection>()
        val anchors = chain.anchors.sortedBy { it.sampleIndex }
        if (anchors.isEmpty() || shotSamples.isEmpty()) return result

        val sampleByIndex = shotSamples.associateBy { it.index }
        val minIdx = shotSamples.first().index
        val maxIdx = shotSamples.last().index

        anchors.forEach { result[it.sampleIndex] = it.det }

        // Backward SAD tracking before first anchor in shot (anchored to avoid background drift)
        val first = anchors.first()
        if (first.sampleIndex > minIdx) {
            val firstSample = sampleByIndex[first.sampleIndex]
            if (firstSample != null) {
                val anchorPatch = extractPatch(firstSample.rgb36x64, first.det.cx, first.det.cy)
                var curPatch = anchorPatch
                var curCx = first.det.cx
                var curCy = first.det.cy
                for (idx in (first.sampleIndex - 1) downTo minIdx) {
                    val s = sampleByIndex[idx] ?: continue
                    val tracked = trackPatchStep(s.rgb36x64, curPatch, curCx, curCy, searchR = 5)
                    val candPatch = extractPatch(s.rgb36x64, tracked.cx, tracked.cy)
                    val anchorDrift = computeMad(candPatch, anchorPatch)
                    val totalShift = hypot(tracked.cx - first.det.cx, tracked.cy - first.det.cy)
                    val src = if (tracked.sad < 38f && anchorDrift < 44f && totalShift <= 0.38f) {
                        curCx = tracked.cx
                        curCy = tracked.cy
                        curPatch = blendPatch(anchorPatch, candPatch, 0.70f)
                        "sad"
                    } else {
                        "hold"
                    }
                    val nx = (curCx - first.det.w * 0.5f).coerceIn(0f, 1f - first.det.w)
                    val ny = (curCy - first.det.h * 0.5f).coerceIn(0f, 1f - first.det.h)
                    result[idx] = first.det.copy(cx = curCx, cy = curCy, x = nx, y = ny, score = first.det.score * 0.8f, source = src)
                }
            }
        }

        // Forward SAD tracking after last anchor in shot (anchored to avoid background drift)
        val last = anchors.last()
        if (last.sampleIndex < maxIdx) {
            val lastSample = sampleByIndex[last.sampleIndex]
            if (lastSample != null) {
                val anchorPatch = extractPatch(lastSample.rgb36x64, last.det.cx, last.det.cy)
                var curPatch = anchorPatch
                var curCx = last.det.cx
                var curCy = last.det.cy
                for (idx in (last.sampleIndex + 1)..maxIdx) {
                    val s = sampleByIndex[idx] ?: continue
                    val tracked = trackPatchStep(s.rgb36x64, curPatch, curCx, curCy, searchR = 5)
                    val candPatch = extractPatch(s.rgb36x64, tracked.cx, tracked.cy)
                    val anchorDrift = computeMad(candPatch, anchorPatch)
                    val totalShift = hypot(tracked.cx - last.det.cx, tracked.cy - last.det.cy)
                    val src = if (tracked.sad < 38f && anchorDrift < 44f && totalShift <= 0.38f) {
                        curCx = tracked.cx
                        curCy = tracked.cy
                        curPatch = blendPatch(anchorPatch, candPatch, 0.70f)
                        "sad"
                    } else {
                        "hold"
                    }
                    val nx = (curCx - last.det.w * 0.5f).coerceIn(0f, 1f - last.det.w)
                    val ny = (curCy - last.det.h * 0.5f).coerceIn(0f, 1f - last.det.h)
                    result[idx] = last.det.copy(cx = curCx, cy = curCy, x = nx, y = ny, score = last.det.score * 0.8f, source = src)
                }
            }
        }

        // Bidirectional interpolation + SAD refinement between anchors inside the same shot
        for (a in 0 until anchors.size - 1) {
            val left = anchors[a]
            val right = anchors[a + 1]
            if (right.sampleIndex - left.sampleIndex <= 1) continue
            val leftSample = sampleByIndex[left.sampleIndex]
            val patchA = leftSample?.let { extractPatch(it.rgb36x64, left.det.cx, left.det.cy) }
            for (idx in (left.sampleIndex + 1) until right.sampleIndex) {
                val f = (idx - left.sampleIndex).toFloat() / (right.sampleIndex - left.sampleIndex).toFloat()
                var cx = left.det.cx + (right.det.cx - left.det.cx) * f
                var cy = left.det.cy + (right.det.cy - left.det.cy) * f
                var src = "interp"
                val s = sampleByIndex[idx]
                if (patchA != null && s != null) {
                    val tr = trackPatchStep(s.rgb36x64, patchA, cx, cy, searchR = 4)
                    val candPatch = extractPatch(s.rgb36x64, tr.cx, tr.cy)
                    if (tr.sad < 36f && computeMad(candPatch, patchA) < 44f) {
                        cx = tr.cx * 0.65f + cx * 0.35f
                        cy = tr.cy * 0.65f + cy * 0.35f
                        src = "sad"
                    }
                }
                val w = (left.det.w + (right.det.w - left.det.w) * f).coerceIn(0.03f, 0.95f)
                val h = (left.det.h + (right.det.h - left.det.h) * f).coerceIn(0.03f, 0.95f)
                val nx = (cx - w * 0.5f).coerceIn(0f, 1f - w)
                val ny = (cy - h * 0.5f).coerceIn(0f, 1f - h)
                result[idx] = RawDetection(
                    label = chain.label,
                    cx = cx.coerceIn(0.01f, 0.99f),
                    cy = cy.coerceIn(0.01f, 0.99f),
                    x = nx,
                    y = ny,
                    w = w,
                    h = h,
                    score = (left.det.score + right.det.score) * 0.45f,
                    source = src
                )
            }
        }
        return result
    }

    private fun consolidateAcrossShots(
        samples: List<SampleFrame>,
        perShotTracks: Map<Int, List<Pair<String, Map<Int, RawDetection>>>>
    ): List<TrackedObjectTrack> {
        val maxSlots = perShotTracks.values.maxOfOrNull { it.size }?.coerceAtMost(3) ?: 0
        if (maxSlots == 0) return emptyList()

        val resultTracks = mutableListOf<TrackedObjectTrack>()
        for (slot in 0 until maxSlots) {
            val keyframes = mutableListOf<TrackedObjectKeyframe>()
            val labelCounts = mutableMapOf<String, Int>()
            var scoreSum = 0f

            for (sample in samples) {
                val shotChains = perShotTracks[sample.shotId] ?: continue
                val pair = shotChains.getOrNull(slot) ?: continue
                val det = pair.second[sample.index] ?: continue
                val lbl = pair.first
                labelCounts[lbl] = (labelCounts[lbl] ?: 0) + 1
                scoreSum += det.score
                keyframes.add(
                    TrackedObjectKeyframe(
                        t = sample.t,
                        shotId = sample.shotId,
                        cx = det.cx,
                        cy = det.cy,
                        x = det.x,
                        y = det.y,
                        w = det.w,
                        h = det.h,
                        gridCell = TrackingExportFormatter.gridCellFor(det.cx, det.cy),
                        score = det.score,
                        source = det.source
                    )
                )
            }
            if (keyframes.isEmpty()) continue
            val mainLabel = labelCounts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.key != "subject" }.thenByDescending { it.value })
                .firstOrNull()?.key ?: "subject"
            val coveragePct = ((keyframes.size.toFloat() / samples.size.toFloat()) * 100f).roundToInt().coerceIn(1, 100)
            // Keep primary track always, and secondary tracks only if they appear in >= 20% of frames
            if (slot == 0 || coveragePct >= 20) {
                resultTracks.add(
                    TrackedObjectTrack(
                        trackId = resultTracks.size,
                        label = mainLabel,
                        avgScore = (scoreSum / keyframes.size).coerceIn(0f, 1f),
                        coveragePct = coveragePct,
                        keyframes = keyframes
                    )
                )
            }
        }
        return resultTracks
    }

    private fun buildSummaryLine(
        tracks: List<TrackedObjectTrack>,
        shotsCount: Int,
        totalSamples: Int
    ): String {
        if (tracks.isEmpty()) {
            return "No objects detected • $shotsCount shot(s) • $totalSamples frames scanned"
        }
        val primary = tracks.first()
        val extra = if (tracks.size > 1) " (+${tracks.size - 1} more)" else ""
        return "${primary.label}$extra • $shotsCount shot(s) • ${primary.keyframes.size} pts (${primary.coveragePct}% coverage)"
    }

    private fun scoreBoxProminence(d: RawDetection): Float {
        val area = d.w * d.h
        val centerDist = hypot(d.cx - 0.5f, d.cy - 0.5f)
        val centerBonus = (1.1f - centerDist).coerceIn(0.4f, 1.1f)
        val subjectBonus = if (d.label in PRIMARY_SUBJECT_LABELS) 1.25f else 1.0f
        return d.score * kotlin.math.sqrt(area.coerceAtLeast(0.01f)) * centerBonus * subjectBonus
    }

    private fun areLabelsCompatible(a: String, b: String): Boolean {
        if (a == b || a == "subject" || b == "subject") return true
        val animalGroup = setOf("cat", "dog", "bear", "sheep", "bird", "teddy bear", "cow", "horse")
        if (a in animalGroup && b in animalGroup) return true
        val vehicleGroup = setOf("car", "truck", "bus", "motorcycle", "bicycle")
        if (a in vehicleGroup && b in vehicleGroup) return true
        return false
    }

    private fun boxIoU(a: RawDetection, b: RawDetection): Float {
        val x1 = max(a.x, b.x)
        val y1 = max(a.y, b.y)
        val x2 = min(a.x + a.w, b.x + b.w)
        val y2 = min(a.y + a.h, b.y + b.h)
        val inter = max(0f, x2 - x1) * max(0f, y2 - y1)
        if (inter <= 0f) return 0f
        val union = a.w * a.h + b.w * b.h - inter
        return if (union > 0f) inter / union else 0f
    }

    private fun computeAlignedSize(aspectW: Int, aspectH: Int, maxEdge: Int): Pair<Int, Int> {
        val aw = max(1, aspectW)
        val ah = max(1, aspectH)
        return if (ah >= aw) {
            val h = maxEdge and 1.inv()
            val w = max(64, ((maxEdge * aw.toFloat()) / ah.toFloat()).roundToInt() and 1.inv())
            w to h
        } else {
            val w = maxEdge and 1.inv()
            val h = max(64, ((maxEdge * ah.toFloat()) / aw.toFloat()).roundToInt() and 1.inv())
            w to h
        }
    }

    private fun createCoverAlignedBitmap(src: Bitmap, outW: Int, outH: Int): Bitmap {
        if (src.width == outW && src.height == outH) return src
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = max(outW.toFloat() / src.width.toFloat(), outH.toFloat() / src.height.toFloat())
        val dw = src.width * scale
        val dh = src.height * scale
        val dx = (outW - dw) * 0.5f
        val dy = (outH - dh) * 0.5f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, Rect(0, 0, src.width, src.height), RectF(dx, dy, dx + dw, dy + dh), paint)
        return out
    }

    private fun extractCompactRgb(bmp: Bitmap): ByteArray {
        val small = Bitmap.createScaledBitmap(bmp, TRK_W, TRK_H, true)
        val pixels = IntArray(TRK_W * TRK_H)
        small.getPixels(pixels, 0, TRK_W, 0, 0, TRK_W, TRK_H)
        if (small !== bmp && !small.isRecycled) small.recycle()
        val out = ByteArray(TRK_W * TRK_H * 3)
        for (i in pixels.indices) {
            val c = pixels[i]
            out[i * 3] = ((c shr 16) and 0xFF).toByte()
            out[i * 3 + 1] = ((c shr 8) and 0xFF).toByte()
            out[i * 3 + 2] = (c and 0xFF).toByte()
        }
        return out
    }

    private fun computeMad(a: ByteArray, b: ByteArray): Float {
        if (a.size != b.size || a.isEmpty()) return 999f
        var sum = 0
        for (i in a.indices) {
            sum += abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
        }
        return sum.toFloat() / a.size.toFloat()
    }

    private fun blendPatch(anchor: ByteArray, cand: ByteArray, anchorWeight: Float = 0.70f): ByteArray {
        if (anchor.size != cand.size) return anchor
        val candWeight = 1f - anchorWeight
        val out = ByteArray(anchor.size)
        for (i in anchor.indices) {
            val a = anchor[i].toInt() and 0xFF
            val c = cand[i].toInt() and 0xFF
            out[i] = (a * anchorWeight + c * candWeight).roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    private data class PatchTrackResult(val cx: Float, val cy: Float, val sad: Float)

    private fun extractPatch(rgb: ByteArray, cx: Float, cy: Float, rPx: Int = 2): ByteArray {
        val px = (cx * TRK_W).roundToInt().coerceIn(rPx, TRK_W - 1 - rPx)
        val py = (cy * TRK_H).roundToInt().coerceIn(rPx, TRK_H - 1 - rPx)
        val side = rPx * 2 + 1
        val patch = ByteArray(side * side * 3)
        var k = 0
        for (dy in -rPx..rPx) {
            for (dx in -rPx..rPx) {
                val idx = ((py + dy) * TRK_W + (px + dx)) * 3
                patch[k++] = rgb[idx]
                patch[k++] = rgb[idx + 1]
                patch[k++] = rgb[idx + 2]
            }
        }
        return patch
    }

    private fun trackPatchStep(
        rgb: ByteArray,
        refPatch: ByteArray,
        predCx: Float,
        predCy: Float,
        searchR: Int,
        rPx: Int = 2
    ): PatchTrackResult {
        val startX = (predCx * TRK_W).roundToInt().coerceIn(rPx, TRK_W - 1 - rPx)
        val startY = (predCy * TRK_H).roundToInt().coerceIn(rPx, TRK_H - 1 - rPx)
        val side = rPx * 2 + 1
        val patchLen = (side * side * 3).toFloat()

        var bestX = startX
        var bestY = startY
        var bestCost = Float.MAX_VALUE

        val minY = max(rPx, startY - searchR)
        val maxY = min(TRK_H - 1 - rPx, startY + searchR)
        val minX = max(rPx, startX - searchR)
        val maxX = min(TRK_W - 1 - rPx, startX + searchR)

        for (sy in minY..maxY) {
            for (sx in minX..maxX) {
                var sad = 0
                var k = 0
                for (dy in -rPx..rPx) {
                    val rowOff = ((sy + dy) * TRK_W + (sx - rPx)) * 3
                    for (dx in 0 until side * 3) {
                        sad += abs((rgb[rowOff + dx].toInt() and 0xFF) - (refPatch[k++].toInt() and 0xFF))
                    }
                }
                val meanSad = sad.toFloat() / patchLen
                val distPen = hypot((sx - startX).toFloat(), (sy - startY).toFloat()) * 1.35f
                val cost = meanSad + distPen
                if (cost < bestCost) {
                    bestCost = cost
                    bestX = sx
                    bestY = sy
                }
            }
        }
        return PatchTrackResult(
            cx = ((bestX + 0.5f) / TRK_W).coerceIn(0.02f, 0.98f),
            cy = ((bestY + 0.5f) / TRK_H).coerceIn(0.02f, 0.98f),
            sad = bestCost
        )
    }

    companion object {
        private const val TRK_W = 36
        private const val TRK_H = 64
        private val PRIMARY_SUBJECT_LABELS = setOf("person", "cat", "dog", "car", "motorcycle", "bicycle", "bird")
    }
}