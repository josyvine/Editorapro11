package com.vineyard.editoraPRO.app.domain.share

import com.vineyard.editoraPRO.app.data.model.ClipAsset
import com.vineyard.editoraPRO.app.data.model.OutputMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class DecodedQrPackage(
    val title: String,
    val instruction: String,
    val scriptText: String,
    val sourceLabel: String
)

/**
 * Dual-payload QR codec that packages User 2 setup instructions + executable JS/JSON scripts
 * into high-capacity QR-Alphanumeric payloads using GZIP compression + Base45 (RFC 9285).
 * Base45 leverages QR's native Alphanumeric mode (~4,296 char capacity vs 2,953 for Byte mode),
 * fitting standard 8-12 KB scripts cleanly inside a single scannable QR code.
 */
object QrScriptCodec {

    private const val PAYLOAD_PREFIX = "EPQR1:"
    private const val MAX_QR_ALPHANUMERIC_CHARS = 4250
    private const val BASE45_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class WireQrPayload(
        val t: String = "",
        val i: String = "",
        val s: String = "",
        val src: String = ""
    )

    fun encodePackage(
        title: String,
        instruction: String,
        scriptText: String,
        sourceLabel: String
    ): String? {
        val cleanScript = scriptText.trim()
        if (cleanScript.isBlank()) return null

        val rawAttempt = compressAndEncode(
            WireQrPayload(
                t = title.trim().take(64),
                i = instruction.trim(),
                s = cleanScript,
                src = sourceLabel.trim().take(40)
            )
        )
        if (rawAttempt.length <= MAX_QR_ALPHANUMERIC_CHARS) {
            return rawAttempt
        }

        // Lossless line-indentation trim if full formatted script exceeds single QR capacity
        val compactScript = cleanScript
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

        val compactAttempt = compressAndEncode(
            WireQrPayload(
                t = title.trim().take(64),
                i = instruction.trim().take(480),
                s = compactScript,
                src = sourceLabel.trim().take(40)
            )
        )
        return if (compactAttempt.length <= MAX_QR_ALPHANUMERIC_CHARS) {
            compactAttempt
        } else {
            null
        }
    }

    fun decodePackage(rawQrPayload: String): DecodedQrPackage? {
        val trimmed = rawQrPayload.trim()
        if (trimmed.isBlank()) return null

        if (trimmed.startsWith(PAYLOAD_PREFIX)) {
            return runCatching {
                val b45Body = trimmed.removePrefix(PAYLOAD_PREFIX)
                val gzBytes = decodeBase45(b45Body)
                val jsonStr = gunzip(gzBytes)
                val wire = json.decodeFromString<WireQrPayload>(jsonStr)
                if (wire.s.isBlank()) return null
                DecodedQrPackage(
                    title = wire.t.ifBlank { "Shared editoraPRO Script" },
                    instruction = wire.i.ifBlank { "Follow Step 2 media upload and tap Run Offline." },
                    scriptText = wire.s,
                    sourceLabel = wire.src.ifBlank { "QR Preset" }
                )
            }.getOrNull()
        }

        // Graceful fallback if scanning an uncompressed plain-text script QR
        if (trimmed.contains("===JSON_RESULT===") || trimmed.contains("renderFrame")) {
            val instrMarker = "===INSTRUCTION_RESULT==="
            val jsonMarker = "===JSON_RESULT==="
            val iIdx = trimmed.indexOf(instrMarker)
            val jIdx = trimmed.indexOf(jsonMarker)
            val instruction = if (iIdx != -1 && jIdx > iIdx) {
                trimmed.substring(iIdx + instrMarker.length, jIdx).trim()
            } else {
                "External script loaded from QR. Upload matching media in Step 2A and tap Run Offline."
            }
            val cleanScript = if (jIdx != -1) trimmed.substring(jIdx).trim() else trimmed
            return DecodedQrPackage(
                title = "Imported Script QR",
                instruction = instruction,
                scriptText = cleanScript,
                sourceLabel = "Plain Script QR"
            )
        }

        return null
    }

    fun buildDefaultInstruction(
        prompt: String,
        clips: List<ClipAsset>,
        hasRefVideo: Boolean,
        hasCustomAudio: Boolean,
        outputMode: OutputMode
    ): String {
        val imgCount = clips.count { it.isImage }
        val vidCount = clips.count { !it.isImage }

        val refLine = if (hasRefVideo) {
            "• Step 1 (Reference): Optional — upload a reference video if you want matching music/timing, or skip."
        } else {
            "• Step 1 (Reference): Skip Step 1 (not needed for this preset)."
        }

        val mediaLine = when {
            imgCount == 0 && vidCount == 0 ->
                "• Step 2A (Media): No media clips required (procedural render), or add optional backdrop media."
            imgCount > 0 && vidCount > 0 ->
                "• Step 2A (Media): Upload $imgCount photo(s) and $vidCount video clip(s)."
            imgCount > 0 ->
                "• Step 2A (Media): Upload $imgCount photo(s)."
            else ->
                "• Step 2A (Media): Upload $vidCount video clip(s)."
        }

        val audioLine = when {
            outputMode == OutputMode.IMAGE -> "• Output Mode: Still Image (${outputMode.label}) — no audio required."
            hasCustomAudio -> "• Audio: Attach a custom music track in Step 2A (recommended)."
            else -> "• Audio: Optional — attach custom music or let script audio run automatically."
        }

        val effectLine = if (prompt.isNotBlank()) {
            "• Prompt / Style: ${prompt.replace('\n', ' ').take(160)}"
        } else {
            "• Prompt / Style: Ready-to-run ${outputMode.label} preset."
        }

        return listOf(refLine, mediaLine, audioLine, effectLine).joinToString("\n")
    }

    fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun compressAndEncode(wire: WireQrPayload): String {
        val rawJson = json.encodeToString(wire)
        val compressed = gzip(rawJson.toByteArray(Charsets.UTF_8))
        return PAYLOAD_PREFIX + encodeBase45(compressed)
    }

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    private fun gunzip(compressed: ByteArray): String {
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
            return gis.readBytes().toString(Charsets.UTF_8)
        }
    }

    private fun encodeBase45(bytes: ByteArray): String {
        val sb = StringBuilder((bytes.size * 3 + 1) / 2)
        var i = 0
        while (i + 1 < bytes.size) {
            val v = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            val c = v / 2025
            val rem = v % 2025
            val b = rem / 45
            val a = rem % 45
            sb.append(BASE45_ALPHABET[a])
            sb.append(BASE45_ALPHABET[b])
            sb.append(BASE45_ALPHABET[c])
            i += 2
        }
        if (i < bytes.size) {
            val v = bytes[i].toInt() and 0xFF
            val b = v / 45
            val a = v % 45
            sb.append(BASE45_ALPHABET[a])
            sb.append(BASE45_ALPHABET[b])
        }
        return sb.toString()
    }

    private fun decodeBase45(encoded: String): ByteArray {
        val bos = ByteArrayOutputStream()
        var i = 0
        val len = encoded.length
        while (i + 2 < len) {
            val a = BASE45_ALPHABET.indexOf(encoded[i])
            val b = BASE45_ALPHABET.indexOf(encoded[i + 1])
            val c = BASE45_ALPHABET.indexOf(encoded[i + 2])
            require(a >= 0 && b >= 0 && c >= 0) { "Invalid Base45 character" }
            val v = a + b * 45 + c * 2025
            require(v <= 65535) { "Base45 overflow" }
            bos.write((v shr 8) and 0xFF)
            bos.write(v and 0xFF)
            i += 3
        }
        if (i < len) {
            require(len - i == 2) { "Truncated Base45 payload" }
            val a = BASE45_ALPHABET.indexOf(encoded[i])
            val b = BASE45_ALPHABET.indexOf(encoded[i + 1])
            require(a >= 0 && b >= 0) { "Invalid Base45 character" }
            val v = a + b * 45
            require(v <= 255) { "Base45 byte overflow" }
            bos.write(v and 0xFF)
        }
        return bos.toByteArray()
    }
}