package com.vineyard.editoraPRO.app.data.model

import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import kotlin.math.max

data class PcmAudioBuffer(
    val samples: FloatArray,
    val sampleRate: Int,
    val channels: Int,
    val durationSec: Float
) {
    fun isEmpty(): Boolean = samples.isEmpty()

    /**
     * Slices this PCM buffer to an exact [startSec, endSec] window.
     * Allows scripts and audio engines to trim audio of any duration cleanly.
     */
    fun slice(startSec: Float, endSec: Float): PcmAudioBuffer {
        val ch = channels.coerceAtLeast(1)
        val sr = sampleRate.coerceAtLeast(8000)
        val totalFrames = samples.size / ch
        val startFrame = ((max(0f, startSec) * sr).toInt()).coerceIn(0, totalFrames)
        val endFrame = ((max(startSec + 0.05f, endSec) * sr).toInt()).coerceIn(startFrame, totalFrames)
        val outFrames = endFrame - startFrame
        if (outFrames <= 0) {
            return PcmAudioBuffer(FloatArray(0), sr, ch, 0f)
        }
        val startSample = startFrame * ch
        val sampleCount = outFrames * ch
        val outSamples = FloatArray(sampleCount)
        System.arraycopy(samples, startSample, outSamples, 0, sampleCount)
        val dur = outFrames.toFloat() / sr.toFloat()
        return PcmAudioBuffer(outSamples, sr, ch, dur)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as PcmAudioBuffer
        if (!samples.contentEquals(other.samples)) return false
        if (sampleRate != other.sampleRate) return false
        if (channels != other.channels) return false
        if (durationSec != other.durationSec) return false
        return true
    }

    override fun hashCode(): Int {
        var result = samples.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + channels
        result = 31 * result + durationSec.hashCode()
        return result
    }
}

data class ClipAsset(
    val id: String,
    val uri: Uri,
    val localFile: File,
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val durationSec: Float,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val audioBuffer: PcmAudioBuffer? = null,
    val audioDurationSec: Float = 0f,
    val thumbnail: Bitmap? = null,
    val contactSheetBase64: String = ""
) {
    /**
     * True duration of the audio track, prioritizing probed header duration or buffer duration
     * so files of any length (e.g. 5m, 15m+) reflect their accurate audio timeline.
     */
    val effectiveAudioDurationSec: Float
        get() = if (hasAudio) {
            if (audioDurationSec > 0f) audioDurationSec else (audioBuffer?.durationSec ?: durationSec)
        } else 0f
}

enum class ReferenceSourceType {
    NONE,
    FILE,
    YOUTUBE
}