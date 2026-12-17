package com.vineyard.editoraPRO.app.data.model

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

@Serializable
enum class OutputMode(val storageId: String, val label: String) {
    VIDEO("video", "Video"),
    IMAGE("image", "Image");

    val isImage: Boolean
        get() = this == IMAGE

    val isVideo: Boolean
        get() = this == VIDEO

    companion object {
        fun fromStorage(raw: String?): OutputMode =
            if (raw == IMAGE.storageId) IMAGE else VIDEO
    }
}

@Serializable
enum class ImageExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String
) {
    PNG(extension = "png", mimeType = "image/png", label = "PNG"),
    JPEG(extension = "jpg", mimeType = "image/jpeg", label = "JPEG");

    val compressFormat: Bitmap.CompressFormat
        get() = if (this == PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG

    companion object {
        fun fromClip(clip: ClipAsset?): ImageExportFormat {
            if (clip == null) return PNG
            val mime = clip.mimeType.lowercase()
            val name = clip.name.lowercase()
            return when {
                mime.contains("png") || name.endsWith(".png") -> PNG
                mime.contains("jpeg") || mime.contains("jpg") || name.endsWith(".jpg") || name.endsWith(".jpeg") -> JPEG
                else -> PNG
            }
        }
    }
}