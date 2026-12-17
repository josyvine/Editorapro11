package com.vineyard.editoraPRO.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class CustomModelFamily(val label: String) {
    AUTO("Auto"),
    DIRECT_MATTE_1STAGE("1-Stage Matte"),
    SAM_1EMBED("SAM (1-Embed)"),
    SAM_HQ_2EMBED("HQ-SAM (2-Embed)"),
    SAM_2_1_3EMBED("SAM 2.1 (3-Embed)")
}

@Serializable
enum class CustomNormPreset(val label: String) {
    AUTO("Auto"),
    IMAGENET("ImageNet"),
    CENTERED_HALF("-0.5..0.5"),
    CENTERED_ONE("-1..1"),
    ZERO_TO_ONE("0..1"),
    SAM_RAW_255("SAM 0..255")
}

@Serializable
enum class CustomOutputHeadMode(val label: String) {
    AUTO("Auto"),
    FIRST_HEAD("First Head"),
    LAST_HEAD("Last Head")
}

@Serializable
enum class CustomActivationMode(val label: String) {
    AUTO("Auto"),
    FORCE_SIGMOID("Sigmoid"),
    ALREADY_PROBABILITY("Prob [0..1]")
}

@Serializable
enum class CustomInputSizeCap(val label: String, val maxPx: Int) {
    AUTO("Auto", 0),
    RES_384("384px", 384),
    RES_512("512px", 512),
    RES_768("768px", 768),
    RES_1024("1024px", 1024)
}

@Serializable
data class CustomVisionSlotProfile(
    val family: CustomModelFamily = CustomModelFamily.AUTO,
    val normPreset: CustomNormPreset = CustomNormPreset.AUTO,
    val outputHeadMode: CustomOutputHeadMode = CustomOutputHeadMode.AUTO,
    val activationMode: CustomActivationMode = CustomActivationMode.AUTO,
    val inputSizeCap: CustomInputSizeCap = CustomInputSizeCap.AUTO,
    val invertMask: Boolean = false,
    val detectedSummary: String = ""
) {
    fun isDirectMatting(): Boolean =
        family == CustomModelFamily.DIRECT_MATTE_1STAGE

    fun isSamFamily(): Boolean =
        family == CustomModelFamily.SAM_1EMBED ||
            family == CustomModelFamily.SAM_HQ_2EMBED ||
            family == CustomModelFamily.SAM_2_1_3EMBED

    fun signatureHash(): Int {
        var h = 17
        h = h * 31 + family.ordinal
        h = h * 31 + normPreset.ordinal
        h = h * 31 + outputHeadMode.ordinal
        h = h * 31 + activationMode.ordinal
        h = h * 31 + inputSizeCap.ordinal
        h = h * 31 + if (invertMask) 1 else 0
        return if (h == 0) 1 else h
    }
}