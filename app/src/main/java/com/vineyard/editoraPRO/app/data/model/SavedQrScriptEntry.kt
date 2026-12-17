package com.vineyard.editoraPRO.app.data.model

import kotlinx.serialization.Serializable

/**
 * Represents a generated QR preset entry bundling User 2 setup instructions
 * alongside the compressed executable edit script (JSON + JS) for offline sharing.
 */
@Serializable
data class SavedQrScriptEntry(
    val id: String = "",
    val title: String = "",
    val instruction: String = "",
    val scriptText: String = "",
    val qrPayload: String = "",
    val sourceLabel: String = "",
    val createdAtMs: Long = 0L,
    val payloadHash: String = ""
)