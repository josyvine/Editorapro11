package com.vineyard.editoraPRO.app.data.model

enum class CustomVisionModelType {
    PHOTO_DETAIL,
    VIDEO_TRACKING
}

data class CustomVisionModelInfo(
    val type: CustomVisionModelType,
    val fileName: String,
    val filePath: String,
    val decoderFilePath: String? = null,
    val fileSizeMb: Float,
    val isLoaded: Boolean = false,
    val errorMsg: String? = null,
    val profile: CustomVisionSlotProfile = CustomVisionSlotProfile()
)