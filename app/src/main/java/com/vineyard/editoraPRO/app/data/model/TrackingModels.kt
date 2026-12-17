package com.vineyard.editoraPRO.app.data.model

import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class TrackedShotSegment(
    val shotId: Int,
    val startSec: Double,
    val endSec: Double
)

@Serializable
data class TrackedObjectKeyframe(
    val t: Double,
    val shotId: Int,
    val cx: Float,
    val cy: Float,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val gridCell: String,
    val score: Float,
    val source: String
)

@Serializable
data class TrackedObjectTrack(
    val trackId: Int,
    val label: String,
    val avgScore: Float,
    val coveragePct: Int,
    val keyframes: List<TrackedObjectKeyframe>
)

@Serializable
data class ClipTrackingReport(
    val clipIndex: Int = -1,
    val sourceRole: String = "clip",
    val clipName: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationSec: Double = 0.0,
    val targetAspectW: Int = 9,
    val targetAspectH: Int = 16,
    val gridCols: Int = 3,
    val gridRows: Int = 5,
    val shots: List<TrackedShotSegment> = emptyList(),
    val tracks: List<TrackedObjectTrack> = emptyList(),
    val summaryLine: String = ""
)

object TrackingExportFormatter {

    fun gridCellFor(cx: Float, cy: Float, cols: Int = 3, rows: Int = 5): String {
        val safeCols = cols.coerceIn(1, 26)
        val safeRows = rows.coerceAtLeast(1)
        val colIdx = (cx.coerceIn(0f, 0.9999f) * safeCols).toInt().coerceIn(0, safeCols - 1)
        val rowIdx = (cy.coerceIn(0f, 0.9999f) * safeRows).toInt().coerceIn(0, safeRows - 1)
        val colLetter = ('A' + colIdx)
        return "$colLetter${rowIdx + 1}"
    }

    fun formatTrackingBundle(
        refTracking: ClipTrackingReport?,
        clipTrackings: List<ClipTrackingReport>
    ): String {
        if (refTracking == null && clipTrackings.isEmpty()) {
            return "{}"
        }

        val root = JSONObject().apply {
            put("coordinateOrigin", "top_left_normalized_0_to_1")
            put("gridLegend", "Columns A..C (left->right), Rows 1..5 (top->bottom)")
            if (refTracking != null) {
                put("referenceTracking", reportToJson(refTracking))
            }
            if (clipTrackings.isNotEmpty()) {
                val clipsArr = JSONArray()
                clipTrackings.forEach { report ->
                    clipsArr.put(reportToJson(report))
                }
                put("userClipsTracking", clipsArr)
            }
        }
        return root.toString(2)
    }

    private fun reportToJson(report: ClipTrackingReport): JSONObject {
        val shotsArr = JSONArray()
        report.shots.forEach { seg ->
            shotsArr.put(
                JSONObject().apply {
                    put("shotId", seg.shotId)
                    put("startSec", round2(seg.startSec))
                    put("endSec", round2(seg.endSec))
                }
            )
        }

        val tracksArr = JSONArray()
        report.tracks.forEach { tr ->
            val framesArr = JSONArray()
            tr.keyframes.forEach { kf ->
                framesArr.put(
                    JSONObject().apply {
                        put("t", round2(kf.t))
                        put("shotId", kf.shotId)
                        put("cx", round3(kf.cx.toDouble()))
                        put("cy", round3(kf.cy.toDouble()))
                        put("x", round3(kf.x.toDouble()))
                        put("y", round3(kf.y.toDouble()))
                        put("w", round3(kf.w.toDouble()))
                        put("h", round3(kf.h.toDouble()))
                        put("cell", kf.gridCell)
                        put("score", round2(kf.score.toDouble()))
                        put("src", kf.source)
                    }
                )
            }
            tracksArr.put(
                JSONObject().apply {
                    put("trackId", tr.trackId)
                    put("label", tr.label)
                    put("avgScore", round2(tr.avgScore.toDouble()))
                    put("coveragePct", tr.coveragePct)
                    put("keyframes", framesArr)
                }
            )
        }

        return JSONObject().apply {
            put("role", report.sourceRole)
            if (report.clipIndex >= 0) put("clipIndex", report.clipIndex)
            put("clipName", report.clipName)
            put("sourceSize", "${report.width}x${report.height}")
            put("targetAspect", "${report.targetAspectW}:${report.targetAspectH}")
            put("durationSec", round2(report.durationSec))
            put("grid", "${report.gridCols}x${report.gridRows}")
            put("shots", shotsArr)
            put("tracks", tracksArr)
        }
    }

    private fun round2(v: Double): Double =
        String.format(Locale.US, "%.2f", v).toDoubleOrNull() ?: ((v * 100.0).roundToInt() / 100.0)

    private fun round3(v: Double): Double =
        String.format(Locale.US, "%.3f", v).toDoubleOrNull() ?: ((v * 1000.0).roundToInt() / 1000.0)
}