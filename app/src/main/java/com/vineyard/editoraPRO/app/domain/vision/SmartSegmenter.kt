package com.vineyard.editoraPRO.app.domain.vision

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.vineyard.editoraPRO.app.data.model.CustomActivationMode
import com.vineyard.editoraPRO.app.data.model.CustomModelFamily
import com.vineyard.editoraPRO.app.data.model.CustomNormPreset
import com.vineyard.editoraPRO.app.data.model.CustomVisionModelType
import com.vineyard.editoraPRO.app.data.model.CustomVisionSlotProfile
import com.vineyard.editoraPRO.app.data.model.DetectedBox
import com.vineyard.editoraPRO.app.data.model.MaskCorrectionPin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SamPointPrompt(
    val x: Float,
    val y: Float,
    val label: Int
)

data class SamPromptOptions(
    val boxes: List<List<Float>> = emptyList(),
    val points: List<SamPointPrompt> = emptyList()
)

data class MaskResult(
    val width: Int,
    val height: Int,
    val data: FloatArray
)

data class CustomModelValidationResult(
    val isValid: Boolean,
    val errorMsg: String? = null,
    val summary: String = "",
    val resolvedEncoderPath: String? = null,
    val resolvedDecoderPath: String? = null,
    val detectedProfile: CustomVisionSlotProfile = CustomVisionSlotProfile()
)

data class CustomModelTestResult(
    val success: Boolean,
    val cutoutBitmap: Bitmap? = null,
    val elapsedMs: Long = 0L,
    val summary: String = "",
    val errorMsg: String? = null
)

/**
 * 5-Model Cooperative Vision Engine + Dual On-Demand Universal Custom ONNX / ZIP Slots:
 * - Tier 1 (Fast All-People MediaPipe): deeplab_v3.tflite (class 15) + selfie_multiclass_256x256.tflite (1 - class 0) with selfie-prioritized fusion.
 * - Tier 2 (Zero-Click Detection & Promptable HD Cutout): efficientdet_lite0.tflite + edge_sam_3x_encoder.onnx + edge_sam_3x_decoder.onnx.
 * - Optional Dual Custom Slots (Mutually Exclusive Lazy Loading, single .onnx OR 2-part encoder+decoder .onnx pair):
 *     * Slot 1 (Photo Detail / Universal Cutout): Universal 1-Stage Matting (BiRefNet-Lite, RMBG-1.4/2.0, IS-Net, U2-Net, MODNet, InSPyReNet) OR 2-Part SAM (SAM 2.1, HQ-SAM, EdgeSAM). Also acts as fallback for video frames if Slot 2 is empty.
 *     * Slot 2 (Video Tracking): SAM 2.1 Tiny ONNX (loaded for video frames when configured).
 * - Interactive Mask Refiner: Bidirectional tracking + EdgeSAM/Custom point prompt injection + local color-aware circle snapping.
 */
class SmartSegmenter(
    private val context: Context,
    private val onLog: (String) -> Unit = {}
) {
    private data class CustomOnnxSpec(
        val imageInputName: String,
        val imageInputType: OnnxJavaType,
        val isNchw: Boolean,
        val isDynamicSpatial: Boolean,
        val inputW: Int,
        val inputH: Int,
        val coordsInputName: String?,
        val coordsInputType: OnnxJavaType?,
        val labelsInputName: String?,
        val labelsInputType: OnnxJavaType?,
        val boxesInputName: String?,
        val boxesInputType: OnnxJavaType?,
        val boxesRank: Int,
        val maskInputName: String?,
        val maskInputType: OnnxJavaType?,
        val maskInputH: Int,
        val maskInputW: Int,
        val hasMaskInputName: String?,
        val hasMaskInputType: OnnxJavaType?,
        val hasMaskInputRank: Int,
        val origSizeInputName: String?,
        val origSizeInputType: OnnxJavaType?,
        val origSizeRank: Int,
        val maskOutputName: String,
        val maskOutputCandidates: List<String>,
        val scoreOutputName: String?,
        val defaultProfile: CustomVisionSlotProfile
    ) {
        val hasPromptInputs: Boolean
            get() = coordsInputName != null || boxesInputName != null
    }

    private data class CustomEncoderSpec(
        val imageInputName: String,
        val imageInputType: OnnxJavaType,
        val imageRank: Int,
        val isDynamicSpatial: Boolean,
        val isNchw: Boolean,
        val inputW: Int,
        val inputH: Int,
        val origSizeInputName: String?,
        val origSizeInputType: OnnxJavaType?,
        val origSizeRank: Int,
        val outputNames: List<String>,
        val isPreprocessWrapper: Boolean = false
    )

    private data class CustomDecoderSpec(
        val embeddingInputs: Map<String, TensorInfo>,
        val coordsInputName: String?,
        val coordsInputType: OnnxJavaType?,
        val labelsInputName: String?,
        val labelsInputType: OnnxJavaType?,
        val boxesInputName: String?,
        val boxesInputType: OnnxJavaType?,
        val boxesRank: Int,
        val maskInputName: String?,
        val maskInputType: OnnxJavaType?,
        val maskInputH: Int,
        val maskInputW: Int,
        val hasMaskInputName: String?,
        val hasMaskInputType: OnnxJavaType?,
        val hasMaskInputRank: Int,
        val origSizeInputName: String?,
        val origSizeInputType: OnnxJavaType?,
        val origSizeRank: Int,
        val maskOutputName: String,
        val maskOutputCandidates: List<String>,
        val scoreOutputName: String?
    )

    private data class CustomPairBundle(
        val encoderSession: OrtSession,
        val encoderSpec: CustomEncoderSpec,
        val decoderSession: OrtSession,
        val decoderSpec: CustomDecoderSpec,
        val encoderToDecoderMap: Map<String, String>,
        val defaultProfile: CustomVisionSlotProfile
    )

    private data class CachedCustomPairEmbedding(
        val frameHash: Int,
        val modelSig: Int,
        val outputs: Map<String, Pair<FloatArray, LongArray>>
    )

    private val appContext = context.applicationContext
    private val initMutex = Mutex()
    private val inferMutex = Mutex()

    private var deepLabSegmenter: ImageSegmenter? = null
    private var multiclassSegmenter: ImageSegmenter? = null
    private var objectDetector: ObjectDetector? = null

    private var ortEnv: OrtEnvironment? = null
    private var samEncoderSession: OrtSession? = null
    private var samDecoderSession: OrtSession? = null

    // Dual on-demand custom vision ONNX paths & profiles (single file or encoder+decoder pair)
    @Volatile
    private var customPhotoModelPath: String? = null

    @Volatile
    private var customPhotoDecoderPath: String? = null

    @Volatile
    private var customPhotoDisplayName: String? = null

    @Volatile
    private var customPhotoProfile: CustomVisionSlotProfile = CustomVisionSlotProfile()

    @Volatile
    private var customVideoModelPath: String? = null

    @Volatile
    private var customVideoDecoderPath: String? = null

    @Volatile
    private var customVideoDisplayName: String? = null

    @Volatile
    private var customVideoProfile: CustomVisionSlotProfile = CustomVisionSlotProfile()

    private var customPhotoSession: OrtSession? = null
    private var customPhotoSpec: CustomOnnxSpec? = null
    private var customPhotoPairBundle: CustomPairBundle? = null

    private var customVideoSession: OrtSession? = null
    private var customVideoSpec: CustomOnnxSpec? = null
    private var customVideoPairBundle: CustomPairBundle? = null

    // Single-frame embedding hold for active custom pair slot (speeds up Step 3 mask pins, cleared on slot unload)
    private var lastCustomPairEmbedding: CachedCustomPairEmbedding? = null

    // Sequential temporal mask state for Slot 2 Video Tracking when mask_input is supported
    private var prevVideoLowResMask: FloatArray? = null
    private var prevVideoLowResW: Int = 0
    private var prevVideoLowResH: Int = 0
    private var prevVideoFrameTimeSec: Float = -1f
    private var prevVideoOutW: Int = 0
    private var prevVideoOutH: Int = 0

    // Multi-frame LRU cache for detections, EdgeSAM embeddings, 1-stage raw mattes, and final masks
    private val maskCache = MaskCacheManager()

    // Pre-allocated reusable 1024x1024 EdgeSAM buffers (protected by inferMutex)
    private var samScaled1024Bmp: Bitmap? = null
    private var samScaled1024Canvas: Canvas? = null
    private var samPixels1024: IntArray? = null
    private var samTensorData1024: FloatArray? = null
    private var samEmptyMaskInput: FloatArray? = null
    private val samScalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val samSrcRect = Rect()
    private val samDstValidRect1024 = Rect()

    fun configureCustomModels(
        photoPath: String?,
        videoPath: String?,
        photoDecoderPath: String? = null,
        videoDecoderPath: String? = null,
        photoProfile: CustomVisionSlotProfile = CustomVisionSlotProfile(),
        videoProfile: CustomVisionSlotProfile = CustomVisionSlotProfile(),
        photoDisplayName: String? = null,
        videoDisplayName: String? = null
    ) {
        customPhotoModelPath = photoPath?.takeIf { it.isNotBlank() && File(it).exists() }
        customPhotoDecoderPath = photoDecoderPath?.takeIf { it.isNotBlank() && File(it).exists() }
        customPhotoProfile = photoProfile
        customPhotoDisplayName = photoDisplayName
        customVideoModelPath = videoPath?.takeIf { it.isNotBlank() && File(it).exists() }
        customVideoDecoderPath = videoDecoderPath?.takeIf { it.isNotBlank() && File(it).exists() }
        customVideoProfile = videoProfile
        customVideoDisplayName = videoDisplayName
        lastCustomPairEmbedding = null
        resetTemporalVideoStateLocked()
    }

    suspend fun setCustomModelPath(
        type: CustomVisionModelType,
        filePath: String?,
        decoderFilePath: String? = null,
        profile: CustomVisionSlotProfile = CustomVisionSlotProfile(),
        displayName: String? = null
    ) {
        val sanitized = filePath?.takeIf { it.isNotBlank() && File(it).exists() }
        val sanitizedDec = decoderFilePath?.takeIf { it.isNotBlank() && File(it).exists() }
        inferMutex.withLock {
            initMutex.withLock {
                when (type) {
                    CustomVisionModelType.PHOTO_DETAIL -> {
                        closeCustomPhotoSessionLocked()
                        customPhotoModelPath = sanitized
                        customPhotoDecoderPath = sanitizedDec
                        customPhotoProfile = profile
                        customPhotoDisplayName = displayName
                    }
                    CustomVisionModelType.VIDEO_TRACKING -> {
                        closeCustomVideoSessionLocked()
                        customVideoModelPath = sanitized
                        customVideoDecoderPath = sanitizedDec
                        customVideoProfile = profile
                        customVideoDisplayName = displayName
                        resetTemporalVideoStateLocked()
                    }
                }
            }
        }
        maskCache.clearSamCaches()
    }

    suspend fun setCustomSlotProfile(
        type: CustomVisionModelType,
        profile: CustomVisionSlotProfile
    ) {
        inferMutex.withLock {
            when (type) {
                CustomVisionModelType.PHOTO_DETAIL -> customPhotoProfile = profile
                CustomVisionModelType.VIDEO_TRACKING -> {
                    customVideoProfile = profile
                    resetTemporalVideoStateLocked()
                }
            }
        }
        maskCache.clearSamCaches()
    }

    fun isDirectMattingSlot(isImage: Boolean): Boolean {
        val usePhotoSlot = isImage || customVideoModelPath.isNullOrBlank()
        val path = if (usePhotoSlot) customPhotoModelPath else customVideoModelPath
        if (path.isNullOrBlank()) return false
        val profile = if (usePhotoSlot) customPhotoProfile else customVideoProfile
        if (profile.isDirectMatting()) return true
        val spec = if (usePhotoSlot) customPhotoSpec else customVideoSpec
        return spec != null && !spec.hasPromptInputs
    }

    fun isCustomSessionLoaded(type: CustomVisionModelType): Boolean = when (type) {
        CustomVisionModelType.PHOTO_DETAIL -> customPhotoSession != null || customPhotoPairBundle != null
        CustomVisionModelType.VIDEO_TRACKING -> customVideoSession != null || customVideoPairBundle != null
    }

    /**
     * Validates a single unified ONNX file OR a 2-file encoder+decoder ONNX pair cleanly on IO,
     * auto-detecting which file is encoder and which is decoder plus model family/norm defaults,
     * then immediately closing temporary sessions (0 MB RAM).
     */
    suspend fun validateCustomModel(
        filePath: String,
        type: CustomVisionModelType
    ): CustomModelValidationResult = validateCustomModelPair(filePath, null, type, null)

    suspend fun validateCustomModelPair(
        primaryPath: String,
        secondaryPath: String?,
        type: CustomVisionModelType,
        originalFileName: String? = null
    ): CustomModelValidationResult = withContext(Dispatchers.IO) {
        val f1 = File(primaryPath)
        if (!f1.exists() || f1.length() <= 1024L) {
            return@withContext CustomModelValidationResult(
                isValid = false,
                errorMsg = "Model file is missing or empty."
            )
        }
        val f2 = secondaryPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (f2 != null && (!f2.exists() || f2.length() <= 1024L)) {
            return@withContext CustomModelValidationResult(
                isValid = false,
                errorMsg = "Second ONNX model file in pair is missing or empty."
            )
        }

        val env = initMutex.withLock {
            if (ortEnv == null) ortEnv = OrtEnvironment.getEnvironment()
            ortEnv
        } ?: return@withContext CustomModelValidationResult(
            isValid = false,
            errorMsg = "ONNX Runtime environment could not be initialized."
        )

        var s1: OrtSession? = null
        var s2: OrtSession? = null
        try {
            val (sess1, err1) = createOrtSessionWithError(env, f1, allowNnapi = false)
            s1 = sess1
            if (sess1 == null) {
                return@withContext CustomModelValidationResult(
                    isValid = false,
                    errorMsg = err1 ?: "Unable to parse ONNX model (${f1.name})."
                )
            }

            if (f2 == null) {
                val (spec, specErr) = inspectCustomGraph(sess1, originalFileName ?: f1.name)
                if (spec == null) {
                    return@withContext CustomModelValidationResult(
                        isValid = false,
                        errorMsg = specErr ?: "Incompatible ONNX input/output graph."
                    )
                }
                val prof = spec.defaultProfile
                return@withContext CustomModelValidationResult(
                    isValid = true,
                    errorMsg = null,
                    summary = "${type.name}: ${prof.detectedSummary}",
                    resolvedEncoderPath = f1.absolutePath,
                    resolvedDecoderPath = null,
                    detectedProfile = prof
                )
            }

            val (sess2, err2) = createOrtSessionWithError(env, f2, allowNnapi = false)
            s2 = sess2
            if (sess2 == null) {
                return@withContext CustomModelValidationResult(
                    isValid = false,
                    errorMsg = err2 ?: "Unable to parse ONNX model (${f2.name})."
                )
            }

            val pairCheck = inspectEncoderDecoderPair(
                s1 = sess1,
                path1 = f1.absolutePath,
                s2 = sess2,
                path2 = f2.absolutePath,
                originalNameHint = originalFileName
            )
            if (pairCheck.errorMsg != null) {
                return@withContext CustomModelValidationResult(
                    isValid = false,
                    errorMsg = pairCheck.errorMsg
                )
            }

            val prof = pairCheck.defaultProfile
            CustomModelValidationResult(
                isValid = true,
                errorMsg = null,
                summary = "${type.name}: ${prof.detectedSummary}",
                resolvedEncoderPath = pairCheck.encoderPath,
                resolvedDecoderPath = pairCheck.decoderPath,
                detectedProfile = prof
            )
        } catch (err: Throwable) {
            CustomModelValidationResult(
                isValid = false,
                errorMsg = err.message ?: "Failed to validate ONNX model."
            )
        } finally {
            runCatching { s1?.close() }
            runCatching { s2?.close() }
        }
    }

    /**
     * Quick 1-tap verification test for SettingsScreen Slot 1/2:
     * Executes active custom slot (or built-in EdgeSAM when empty) on a sample photo
     * and returns transparent cutout preview + exact latency + active profile summary.
     */
    suspend fun testCustomModelOnBitmap(
        source: Bitmap,
        type: CustomVisionModelType
    ): CustomModelTestResult = withContext(Dispatchers.Default) {
        if (source.isRecycled || source.width <= 1 || source.height <= 1) {
            return@withContext CustomModelTestResult(success = false, errorMsg = "Invalid sample image.")
        }
        val isImage = (type == CustomVisionModelType.PHOTO_DETAIL)
        val maxEdge = 480
        val aspect = source.width.toFloat() / source.height.coerceAtLeast(1).toFloat()
        val outW: Int
        val outH: Int
        if (aspect >= 1f) {
            outW = min(source.width, maxEdge).coerceAtLeast(64)
            outH = (outW / aspect).roundToInt().coerceAtLeast(64)
        } else {
            outH = min(source.height, maxEdge).coerceAtLeast(64)
            outW = (outH * aspect).roundToInt().coerceAtLeast(64)
        }

        val startMs = SystemClock.elapsedRealtime()
        return@withContext try {
            val mask = getSamMask(
                source = source,
                outW = outW,
                outH = outH,
                promptOpts = SamPromptOptions(),
                pins = emptyList(),
                tSec = 0f,
                isImage = isImage
            )
            val elapsed = SystemClock.elapsedRealtime() - startMs
            val useSoftAlpha = isDirectMattingSlot(isImage)
            val cutout = applyMaskToCutout(
                source = source,
                mask = mask,
                feather = if (useSoftAlpha) 0.02f else 0.45f,
                hardEdge = false,
                threshold = 0.5f,
                preserveSoftAlpha = useSoftAlpha
            )
            val activePath = if (isImage || customVideoModelPath.isNullOrBlank()) customPhotoModelPath else customVideoModelPath
            val activeProfile = if (isImage || customVideoModelPath.isNullOrBlank()) customPhotoProfile else customVideoProfile
            val label = if (!activePath.isNullOrBlank()) {
                activeProfile.detectedSummary.ifBlank { activeProfile.family.label }
            } else {
                "Built-in EdgeSAM-3x"
            }
            CustomModelTestResult(
                success = true,
                cutoutBitmap = cutout,
                elapsedMs = elapsed,
                summary = "$label (${outW}x${outH})"
            )
        } catch (err: Throwable) {
            CustomModelTestResult(
                success = false,
                elapsedMs = SystemClock.elapsedRealtime() - startMs,
                errorMsg = err.message ?: "Test execution failed."
            )
        }
    }

    private fun assetExists(name: String): Boolean = runCatching {
        appContext.assets.open(name).use { true }
    }.getOrDefault(false)

    private fun ensureSegmenterWithDelegate(assetName: String): ImageSegmenter? {
        if (!assetExists(assetName)) {
            onLog("Model asset missing: $assetName")
            return null
        }
        return runCatching {
            val baseOpts = BaseOptions.builder()
                .setModelAssetPath(assetName)
                .setDelegate(Delegate.CPU)
                .build()
            val opts = ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(baseOpts)
                .setRunningMode(RunningMode.IMAGE)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build()
            ImageSegmenter.createFromOptions(appContext, opts)
        }.getOrElse { cpuErr ->
            onLog("CPU delegate failed for $assetName (${cpuErr.message}).")
            null
        }
    }

    private suspend fun ensureTier1Ready() = initMutex.withLock {
        if (deepLabSegmenter == null) {
            deepLabSegmenter = ensureSegmenterWithDelegate(MODEL_DEEPLAB)
            if (deepLabSegmenter != null) onLog("Tier 1 loaded: $MODEL_DEEPLAB")
        }
        if (multiclassSegmenter == null) {
            multiclassSegmenter = ensureSegmenterWithDelegate(MODEL_SELFIE_MULTICLASS)
            if (multiclassSegmenter != null) onLog("Tier 1 loaded: $MODEL_SELFIE_MULTICLASS")
        }
    }

    private suspend fun ensureDetectorReady() = initMutex.withLock {
        if (objectDetector == null && assetExists(MODEL_EFFICIENTDET)) {
            objectDetector = runCatching {
                val baseOpts = BaseOptions.builder()
                    .setModelAssetPath(MODEL_EFFICIENTDET)
                    .setDelegate(Delegate.CPU)
                    .build()
                val opts = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(baseOpts)
                    .setRunningMode(RunningMode.IMAGE)
                    .setScoreThreshold(0.25f)
                    .setMaxResults(12)
                    .build()
                ObjectDetector.createFromOptions(appContext, opts)
            }.getOrElse { err ->
                onLog("Tier 2 detector load failed for $MODEL_EFFICIENTDET (${err.message}).")
                null
            }
            if (objectDetector != null) onLog("Tier 2 loaded: $MODEL_EFFICIENTDET")
        }
    }

    private fun copyOnnxAssetToFilesDir(assetName: String): File? {
        if (!assetExists(assetName)) return null
        val dir = File(appContext.filesDir, "onnx_models").apply { mkdirs() }
        val outFile = File(dir, assetName)
        if (outFile.exists() && outFile.length() > 100_000L) return outFile
        return runCatching {
            appContext.assets.open(assetName).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                }
            }
            outFile
        }.getOrNull()
    }

    private suspend fun ensureEdgeSamReady() = initMutex.withLock {
        ensureEdgeSamLocked()
    }

    private fun ensureEdgeSamLocked() {
        // Keep dormant custom slots unloaded (0 MB RAM) whenever built-in EdgeSAM runs
        closeCustomPhotoSessionLocked()
        closeCustomVideoSessionLocked()

        if (ortEnv == null) {
            ortEnv = OrtEnvironment.getEnvironment()
        }
        val env = ortEnv ?: return
        if (samEncoderSession == null) {
            val encFile = copyOnnxAssetToFilesDir(MODEL_EDGE_SAM_ENCODER)
            if (encFile != null) {
                samEncoderSession = createOrtSession(env, encFile)
                if (samEncoderSession != null) onLog("Tier 2 mmap-loaded: $MODEL_EDGE_SAM_ENCODER")
            }
        }
        if (samDecoderSession == null) {
            val decFile = copyOnnxAssetToFilesDir(MODEL_EDGE_SAM_DECODER)
            if (decFile != null) {
                samDecoderSession = createOrtSession(env, decFile)
                if (samDecoderSession != null) onLog("Tier 2 mmap-loaded: $MODEL_EDGE_SAM_DECODER")
            }
        }
    }

    private fun unloadEdgeSamLocked() {
        runCatching { samEncoderSession?.close() }
        runCatching { samDecoderSession?.close() }
        samEncoderSession = null
        samDecoderSession = null
    }

    private fun closeCustomPhotoSessionLocked() {
        var closedAny = false
        if (customPhotoSession != null) {
            runCatching { customPhotoSession?.close() }
            customPhotoSession = null
            customPhotoSpec = null
            closedAny = true
        }
        if (customPhotoPairBundle != null) {
            runCatching { customPhotoPairBundle?.encoderSession?.close() }
            runCatching { customPhotoPairBundle?.decoderSession?.close() }
            customPhotoPairBundle = null
            closedAny = true
        }
        if (closedAny) {
            lastCustomPairEmbedding = null
            onLog("Custom Photo session unloaded (0 MB RAM).")
        }
    }

    private fun closeCustomVideoSessionLocked() {
        var closedAny = false
        if (customVideoSession != null) {
            runCatching { customVideoSession?.close() }
            customVideoSession = null
            customVideoSpec = null
            closedAny = true
        }
        if (customVideoPairBundle != null) {
            runCatching { customVideoPairBundle?.encoderSession?.close() }
            runCatching { customVideoPairBundle?.decoderSession?.close() }
            customVideoPairBundle = null
            closedAny = true
        }
        if (closedAny) {
            lastCustomPairEmbedding = null
            resetTemporalVideoStateLocked()
            onLog("Custom Video session unloaded (0 MB RAM).")
        }
    }

    private fun resetTemporalVideoStateLocked() {
        prevVideoLowResMask = null
        prevVideoLowResW = 0
        prevVideoLowResH = 0
        prevVideoFrameTimeSec = -1f
        prevVideoOutW = 0
        prevVideoOutH = 0
    }

    private sealed class ActiveCustomSlot {
        data class Single(val session: OrtSession, val spec: CustomOnnxSpec) : ActiveCustomSlot()
        data class Pair(val bundle: CustomPairBundle) : ActiveCustomSlot()
    }

    private suspend fun ensureCustomSessionLocked(isImage: Boolean): ActiveCustomSlot? = initMutex.withLock {
        if (ortEnv == null) {
            ortEnv = OrtEnvironment.getEnvironment()
        }
        val env = ortEnv ?: return@withLock null
        val usePhotoSlot = isImage || customVideoModelPath.isNullOrBlank()

        if (usePhotoSlot) {
            closeCustomVideoSessionLocked()
            unloadEdgeSamLocked()

            customPhotoPairBundle?.let { return@withLock ActiveCustomSlot.Pair(it) }
            val existingSingle = customPhotoSession
            val existingSpec = customPhotoSpec
            if (existingSingle != null && existingSpec != null) {
                return@withLock ActiveCustomSlot.Single(existingSingle, existingSpec)
            }

            val path = customPhotoModelPath ?: return@withLock null
            val decPath = customPhotoDecoderPath
            if (!decPath.isNullOrBlank()) {
                val bundle = loadCustomPairBundle(
                    env = env,
                    encPath = path,
                    decPath = decPath,
                    label = "Slot 1 Custom Photo",
                    nameHint = customPhotoDisplayName ?: customPhotoProfile.detectedSummary.takeIf { it.isNotBlank() }
                ) ?: return@withLock null
                customPhotoPairBundle = bundle
                return@withLock ActiveCustomSlot.Pair(bundle)
            } else {
                val file = File(path)
                if (!file.exists()) {
                    customPhotoModelPath = null
                    return@withLock null
                }
                val (session, err) = createOrtSessionWithError(env, file, allowNnapi = false)
                if (session == null) {
                    onLog("Custom Photo model load failed (${err ?: "unknown"}); falling back to EdgeSAM.")
                    return@withLock null
                }
                val nameHint = customPhotoDisplayName ?: customPhotoProfile.detectedSummary.ifBlank { file.name }
                val (spec, specErr) = inspectCustomGraph(session, nameHint)
                if (spec == null) {
                    runCatching { session.close() }
                    onLog("Custom Photo graph invalid (${specErr ?: "unknown"}); falling back to EdgeSAM.")
                    return@withLock null
                }
                customPhotoSession = session
                customPhotoSpec = spec
                if (customPhotoProfile.family == CustomModelFamily.AUTO) {
                    customPhotoProfile = spec.defaultProfile
                }
                onLog("Slot 1 Custom Photo mmap-loaded: ${file.name} (${spec.defaultProfile.detectedSummary})")
                return@withLock ActiveCustomSlot.Single(session, spec)
            }
        } else {
            closeCustomPhotoSessionLocked()
            unloadEdgeSamLocked()

            customVideoPairBundle?.let { return@withLock ActiveCustomSlot.Pair(it) }
            val existingSingle = customVideoSession
            val existingSpec = customVideoSpec
            if (existingSingle != null && existingSpec != null) {
                return@withLock ActiveCustomSlot.Single(existingSingle, existingSpec)
            }

            val path = customVideoModelPath ?: return@withLock null
            val decPath = customVideoDecoderPath
            if (!decPath.isNullOrBlank()) {
                val bundle = loadCustomPairBundle(
                    env = env,
                    encPath = path,
                    decPath = decPath,
                    label = "Slot 2 Custom Video",
                    nameHint = customVideoDisplayName ?: customVideoProfile.detectedSummary.takeIf { it.isNotBlank() }
                ) ?: return@withLock null
                customVideoPairBundle = bundle
                return@withLock ActiveCustomSlot.Pair(bundle)
            } else {
                val file = File(path)
                if (!file.exists()) {
                    customVideoModelPath = null
                    return@withLock null
                }
                val (session, err) = createOrtSessionWithError(env, file, allowNnapi = false)
                if (session == null) {
                    onLog("Custom Video model load failed (${err ?: "unknown"}); falling back to EdgeSAM.")
                    return@withLock null
                }
                val nameHint = customVideoDisplayName ?: customVideoProfile.detectedSummary.ifBlank { file.name }
                val (spec, specErr) = inspectCustomGraph(session, nameHint)
                if (spec == null) {
                    runCatching { session.close() }
                    onLog("Custom Video graph invalid (${specErr ?: "unknown"}); falling back to EdgeSAM.")
                    return@withLock null
                }
                customVideoSession = session
                customVideoSpec = spec
                if (customVideoProfile.family == CustomModelFamily.AUTO) {
                    customVideoProfile = spec.defaultProfile
                }
                onLog("Slot 2 Custom Video mmap-loaded: ${file.name} (${spec.defaultProfile.detectedSummary})")
                return@withLock ActiveCustomSlot.Single(session, spec)
            }
        }
    }

    private fun loadCustomPairBundle(
        env: OrtEnvironment,
        encPath: String,
        decPath: String,
        label: String,
        nameHint: String? = null
    ): CustomPairBundle? {
        val encFile = File(encPath)
        val decFile = File(decPath)
        if (!encFile.exists() || !decFile.exists()) {
            onLog("$label pair file missing; falling back to EdgeSAM.")
            return null
        }
        val (encSession, encErr) = createOrtSessionWithError(env, encFile, allowNnapi = false)
        if (encSession == null) {
            onLog("$label encoder load failed (${encErr ?: "unknown"}); falling back to EdgeSAM.")
            return null
        }
        val (decSession, decErr) = createOrtSessionWithError(env, decFile, allowNnapi = false)
        if (decSession == null) {
            runCatching { encSession.close() }
            onLog("$label decoder load failed (${decErr ?: "unknown"}); falling back to EdgeSAM.")
            return null
        }
        val pair = inspectEncoderDecoderPair(encSession, encFile.absolutePath, decSession, decFile.absolutePath, nameHint)
        if (pair.errorMsg != null || pair.encoderSpec == null || pair.decoderSpec == null) {
            runCatching { encSession.close() }
            runCatching { decSession.close() }
            onLog("$label pair validation failed (${pair.errorMsg ?: "unknown"}); falling back to EdgeSAM.")
            return null
        }
        val resolvedEncSess = if (pair.encoderPath == encFile.absolutePath) encSession else decSession
        val resolvedDecSess = if (pair.decoderPath == decFile.absolutePath) decSession else encSession
        onLog("$label 2-part pair mmap-loaded: ${File(pair.encoderPath!!).name} + ${File(pair.decoderPath!!).name} (${pair.encoderSpec.inputW}x${pair.encoderSpec.inputH})")
        return CustomPairBundle(
            encoderSession = resolvedEncSess,
            encoderSpec = pair.encoderSpec,
            decoderSession = resolvedDecSess,
            decoderSpec = pair.decoderSpec,
            encoderToDecoderMap = pair.embeddingMapping,
            defaultProfile = pair.defaultProfile
        )
    }

    private fun createOrtSession(env: OrtEnvironment, modelFile: File): OrtSession? {
        return createOrtSessionWithError(env, modelFile, allowNnapi = true).first
    }

    private fun createOrtSessionWithError(
        env: OrtEnvironment,
        modelFile: File,
        allowNnapi: Boolean
    ): Pair<OrtSession?, String?> {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        if (allowNnapi) {
            val nnapiAttempt = runCatching {
                val opts = OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    setIntraOpNumThreads(threads)
                    setInterOpNumThreads(1)
                    runCatching { addNnapi() }
                }
                env.createSession(modelFile.absolutePath, opts)
            }.getOrNull()
            if (nnapiAttempt != null) return nnapiAttempt to null
        }

        return try {
            val cpuOpts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
            }
            env.createSession(modelFile.absolutePath, cpuOpts) to null
        } catch (err: Throwable) {
            null to (err.message ?: err::class.java.simpleName)
        }
    }

    private data class PairInspectionResult(
        val encoderPath: String? = null,
        val decoderPath: String? = null,
        val encoderSpec: CustomEncoderSpec? = null,
        val decoderSpec: CustomDecoderSpec? = null,
        val embeddingMapping: Map<String, String> = emptyMap(),
        val defaultProfile: CustomVisionSlotProfile = CustomVisionSlotProfile(),
        val errorMsg: String? = null
    )

    private fun describeSessionSignature(name: String, session: OrtSession): String {
        val ins = session.inputInfo.entries.joinToString(", ") { (k, v) ->
            val ti = v.info as? TensorInfo
            "$k:${ti?.shape?.contentToString() ?: "?"}"
        }
        val outs = session.outputInfo.entries.joinToString(", ") { (k, v) ->
            val ti = v.info as? TensorInfo
            "$k:${ti?.shape?.contentToString() ?: "?"}"
        }
        return "$name[in=($ins), out=($outs)]"
    }

    private fun inspectEncoderDecoderPair(
        s1: OrtSession,
        path1: String,
        s2: OrtSession,
        path2: String,
        originalNameHint: String? = null
    ): PairInspectionResult {
        val enc1 = inspectAsEncoder(s1, path1)
        val dec2 = inspectAsDecoder(s2)
        if (enc1 != null && dec2 != null) {
            val map = matchEncoderOutputsToDecoder(s1, dec2)
            if (map != null) {
                val prof = detectDefaultPairProfile(enc1, dec2, originalNameHint ?: File(path1).name)
                return PairInspectionResult(path1, path2, enc1, dec2, map, prof, null)
            }
        }
        val enc2 = inspectAsEncoder(s2, path2)
        val dec1 = inspectAsDecoder(s1)
        if (enc2 != null && dec1 != null) {
            val map = matchEncoderOutputsToDecoder(s2, dec1)
            if (map != null) {
                val prof = detectDefaultPairProfile(enc2, dec1, originalNameHint ?: File(path2).name)
                return PairInspectionResult(path2, path1, enc2, dec1, map, prof, null)
            }
        }

        val sig1 = describeSessionSignature(File(path1).name, s1)
        val sig2 = describeSessionSignature(File(path2).name, s2)
        return PairInspectionResult(
            errorMsg = "Could not match encoder + decoder ONNX pair ($sig1 vs $sig2)."
        )
    }

    private fun detectDefaultPairProfile(
        encSpec: CustomEncoderSpec,
        decSpec: CustomDecoderSpec,
        fileNameHint: String
    ): CustomVisionSlotProfile {
        val adapterEnc = CustomOnnxModelAdapter.EncoderSpec(
            imageInputName = encSpec.imageInputName,
            imageInputType = encSpec.imageInputType,
            imageRank = encSpec.imageRank,
            isDynamicSpatial = encSpec.isDynamicSpatial,
            isNchw = encSpec.isNchw,
            inputW = encSpec.inputW,
            inputH = encSpec.inputH,
            origSizeInputName = encSpec.origSizeInputName,
            origSizeInputType = encSpec.origSizeInputType,
            origSizeRank = encSpec.origSizeRank,
            outputNames = encSpec.outputNames,
            isPreprocessWrapper = encSpec.isPreprocessWrapper
        )
        val adapterDec = CustomOnnxModelAdapter.DecoderSpec(
            embeddingInputs = decSpec.embeddingInputs,
            coordsInputName = decSpec.coordsInputName,
            coordsInputType = decSpec.coordsInputType,
            labelsInputName = decSpec.labelsInputName,
            labelsInputType = decSpec.labelsInputType,
            boxesInputName = decSpec.boxesInputName,
            boxesInputType = decSpec.boxesInputType,
            boxesRank = decSpec.boxesRank,
            maskInputName = decSpec.maskInputName,
            maskInputType = decSpec.maskInputType,
            maskInputH = decSpec.maskInputH,
            maskInputW = decSpec.maskInputW,
            hasMaskInputName = decSpec.hasMaskInputName,
            hasMaskInputType = decSpec.hasMaskInputType,
            hasMaskInputRank = decSpec.hasMaskInputRank,
            origSizeInputName = decSpec.origSizeInputName,
            origSizeInputType = decSpec.origSizeInputType,
            origSizeRank = decSpec.origSizeRank,
            maskOutputCandidates = decSpec.maskOutputCandidates,
            scoreOutputName = decSpec.scoreOutputName
        )
        return CustomOnnxModelAdapter.detectDefaultPairProfile(adapterEnc, adapterDec, fileNameHint)
    }

    private fun inspectAsEncoder(session: OrtSession, path: String? = null): CustomEncoderSpec? {
        val inputs = session.inputInfo
        val outputs = session.outputInfo
        if (inputs.isEmpty() || outputs.isEmpty()) return null

        // Encoders must NOT require prompt inputs or embedding inputs
        val hasDecoderInputs = inputs.keys.any { k ->
            val l = k.lowercase()
            l in setOf("point_coords", "coords", "points", "point_labels", "labels", "image_embeddings", "image_embed", "mask_input")
        }
        if (hasDecoderInputs) return null

        var imageInputName: String? = null
        var imageInfo: TensorInfo? = null
        var origSizeName: String? = null
        var origSizeType: OnnxJavaType? = null
        var origSizeRank = 1

        for ((name, node) in inputs) {
            val ti = node.info as? TensorInfo ?: return null
            val lower = name.lowercase()
            if (lower in setOf("orig_im_size", "im_size", "original_size", "image_size", "orig_size")) {
                origSizeName = name
                origSizeType = ti.type
                origSizeRank = ti.shape.size
            } else if ((ti.shape.size == 4 || ti.shape.size == 3) && imageInputName == null) {
                imageInputName = name
                imageInfo = ti
            } else {
                return null
            }
        }

        val imgName = imageInputName ?: return null
        val ti = imageInfo ?: return null
        if (ti.type != OnnxJavaType.FLOAT && ti.type != OnnxJavaType.FLOAT16 && ti.type != OnnxJavaType.UINT8) return null

        val s = ti.shape
        val isNchw: Boolean
        val rawH: Long
        val rawW: Long
        when (s.size) {
            4 -> {
                isNchw = !(s[3] == 3L && s[1] != 3L)
                rawH = if (isNchw) s[2] else s[1]
                rawW = if (isNchw) s[3] else s[2]
            }
            3 -> {
                isNchw = (s[0] == 3L && s[2] != 3L)
                rawH = if (isNchw) s[1] else s[0]
                rawW = if (isNchw) s[2] else s[1]
            }
            else -> return null
        }

        val isDynamicSpatial = (rawH <= 0L || rawW <= 0L)
        val inputH = if (rawH in 16L..2048L) rawH.toInt() else 1024
        val inputW = if (rawW in 16L..2048L) rawW.toInt() else 1024

        val isPreprocessWrapper = (path?.let { p ->
            val l = File(p).name.lowercase()
            l.contains("preprocess") || l.contains("prep")
        } ?: false) || session.inputInfo.keys.any {
            val l = it.lowercase()
            l.contains("preprocess") || l.contains("prep")
        }

        return CustomEncoderSpec(
            imageInputName = imgName,
            imageInputType = ti.type,
            imageRank = s.size,
            isDynamicSpatial = isDynamicSpatial,
            isNchw = isNchw,
            inputW = inputW,
            inputH = inputH,
            origSizeInputName = origSizeName,
            origSizeInputType = origSizeType,
            origSizeRank = origSizeRank,
            outputNames = outputs.keys.toList(),
            isPreprocessWrapper = isPreprocessWrapper
        )
    }

    private fun inspectAsDecoder(session: OrtSession): CustomDecoderSpec? {
        val inputs = session.inputInfo
        val outputs = session.outputInfo
        if (inputs.isEmpty() || outputs.isEmpty()) return null

        val embeddingInputs = mutableMapOf<String, TensorInfo>()
        var coordsName: String? = null
        var coordsType: OnnxJavaType? = null
        var labelsName: String? = null
        var labelsType: OnnxJavaType? = null
        var boxesName: String? = null
        var boxesType: OnnxJavaType? = null
        var boxesRank = 0
        var maskInName: String? = null
        var maskInType: OnnxJavaType? = null
        var maskInH = 256
        var maskInW = 256
        var hasMaskName: String? = null
        var hasMaskType: OnnxJavaType? = null
        var hasMaskRank = 1
        var origSizeName: String? = null
        var origSizeType: OnnxJavaType? = null
        var origSizeRank = 1

        for ((name, node) in inputs) {
            val ti = node.info as? TensorInfo ?: return null
            val lower = name.lowercase()
            when {
                lower in setOf("point_coords", "coords", "points", "input_points", "points_coord") -> {
                    coordsName = name
                    coordsType = ti.type
                }
                lower in setOf("point_labels", "labels", "input_labels", "point_label") -> {
                    labelsName = name
                    labelsType = ti.type
                }
                lower in setOf("boxes", "box_coords", "bboxes", "input_boxes", "box") -> {
                    boxesName = name
                    boxesType = ti.type
                    boxesRank = ti.shape.size
                }
                lower in setOf("mask_input", "prev_mask", "low_res_mask_input", "masks_input") -> {
                    maskInName = name
                    maskInType = ti.type
                    if (ti.shape.size == 4) {
                        maskInH = if (ti.shape[2] in 16L..2048L) ti.shape[2].toInt() else 256
                        maskInW = if (ti.shape[3] in 16L..2048L) ti.shape[3].toInt() else 256
                    }
                }
                lower in setOf("has_mask_input", "has_mask") -> {
                    hasMaskName = name
                    hasMaskType = ti.type
                    hasMaskRank = ti.shape.size
                }
                lower in setOf("orig_im_size", "im_size", "original_size", "image_size", "orig_size") -> {
                    origSizeName = name
                    origSizeType = ti.type
                    origSizeRank = ti.shape.size
                }
                else -> {
                    embeddingInputs[name] = ti
                }
            }
        }

        if (embeddingInputs.isEmpty() || (coordsName == null && boxesName == null)) {
            return null
        }

        val maskCandidates = mutableListOf<Pair<String, Int>>()
        var scoreOutName: String? = null

        for ((name, node) in outputs) {
            val ti = node.info as? TensorInfo ?: continue
            val shape = ti.shape
            val lower = name.lowercase()
            if ((shape.size == 2 && (shape[1] <= 8L) && (lower.contains("iou") || lower.contains("score"))) ||
                (shape.size == 1 && (shape[0] <= 8L) && (lower.contains("iou") || lower.contains("score")))
            ) {
                if (scoreOutName == null) scoreOutName = name
                continue
            }

            val isValidMaskTensor = when (shape.size) {
                4 -> shape[1] <= 16L || shape[3] <= 16L
                3 -> shape[0] <= 16L || shape[2] <= 16L
                2 -> (shape[0] >= 16L || shape[0] <= 0L) && (shape[1] >= 16L || shape[1] <= 0L)
                else -> false
            }
            if (isValidMaskTensor) {
                var priority = 1
                if (lower.contains("mask") || lower.contains("alpha") || lower.contains("matte") || lower.contains("pred")) priority += 5
                if (lower.contains("high_res") || lower == "masks") priority += 3
                if (shape.size == 4) priority += 2
                maskCandidates.add(name to priority)
            }
        }

        if (maskCandidates.isEmpty()) return null
        val sortedCandidates = maskCandidates.sortedByDescending { it.second }.map { it.first }
        val maskOutName = sortedCandidates.first()

        return CustomDecoderSpec(
            embeddingInputs = embeddingInputs,
            coordsInputName = coordsName,
            coordsInputType = coordsType,
            labelsInputName = labelsName,
            labelsInputType = labelsType,
            boxesInputName = boxesName,
            boxesInputType = boxesType,
            boxesRank = boxesRank,
            maskInputName = maskInName,
            maskInputType = maskInType,
            maskInputH = maskInH,
            maskInputW = maskInW,
            hasMaskInputName = hasMaskName,
            hasMaskInputType = hasMaskType,
            hasMaskInputRank = hasMaskRank,
            origSizeInputName = origSizeName,
            origSizeInputType = origSizeType,
            origSizeRank = origSizeRank,
            maskOutputName = maskOutName,
            maskOutputCandidates = sortedCandidates,
            scoreOutputName = scoreOutName
        )
    }

    private fun shapesCompatible(encShape: LongArray, decShape: LongArray): Boolean {
        if (encShape.size != decShape.size) return false
        for (i in encShape.indices) {
            val e = encShape[i]
            val d = decShape[i]
            if (e > 0L && d > 0L && e != d) return false
        }
        return true
    }

    private fun matchEncoderOutputsToDecoder(
        encoder: OrtSession,
        decoderSpec: CustomDecoderSpec
    ): Map<String, String>? {
        val encOutputInfo = encoder.outputInfo
        val encOutputs = encOutputInfo.keys.toList()
        val decEmbKeys = decoderSpec.embeddingInputs.keys.toList()
        if (encOutputs.isEmpty() || decEmbKeys.isEmpty()) return null

        val result = mutableMapOf<String, String>() // decInputName -> encOutputName
        val usedEncOutputs = mutableSetOf<String>()

        // Pass 1: Exact, case-insensitive, and common SAM / HQ-SAM / SAM2 alias matching
        for (decName in decEmbKeys) {
            val decLower = decName.lowercase()
            val matched = encOutputs.firstOrNull { it == decName && it !in usedEncOutputs }
                ?: encOutputs.firstOrNull { it.equals(decName, ignoreCase = true) && it !in usedEncOutputs }
                ?: when {
                    decLower in setOf("image_embeddings", "image_embed", "embeddings", "img_embed", "image_embedding") ->
                        encOutputs.firstOrNull {
                            it !in usedEncOutputs && it.lowercase() in setOf(
                                "image_embeddings", "image_embed", "embeddings", "img_embed", "image_embedding"
                            )
                        }
                    decLower in setOf("interm_embeddings", "early_embeddings", "interm_embeds", "hq_feats", "interm_embedding") ->
                        encOutputs.firstOrNull {
                            it !in usedEncOutputs && it.lowercase() in setOf(
                                "interm_embeddings", "early_embeddings", "interm_embeds", "hq_feats", "interm_embedding"
                            )
                        }
                    decLower.contains("high_res") ->
                        encOutputs.firstOrNull {
                            it !in usedEncOutputs && it.lowercase().contains("high_res") &&
                                shapesCompatible(
                                    (encOutputInfo[it]?.info as? TensorInfo)?.shape ?: longArrayOf(),
                                    decoderSpec.embeddingInputs[decName]?.shape ?: longArrayOf()
                                )
                        }
                    else -> null
                }
            if (matched != null) {
                result[decName] = matched
                usedEncOutputs.add(matched)
            }
        }

        // Pass 2: Match remaining embedding inputs by exact tensor rank & dimension compatibility
        val remainingDec = decEmbKeys.filter { it !in result }
        if (remainingDec.isNotEmpty()) {
            for (decName in remainingDec) {
                val decShape = decoderSpec.embeddingInputs[decName]?.shape ?: continue
                val shapeMatch = encOutputs.firstOrNull { encName ->
                    if (encName in usedEncOutputs) return@firstOrNull false
                    val encShape = (encOutputInfo[encName]?.info as? TensorInfo)?.shape ?: return@firstOrNull false
                    shapesCompatible(encShape, decShape)
                }
                if (shapeMatch != null) {
                    result[decName] = shapeMatch
                    usedEncOutputs.add(shapeMatch)
                }
            }
        }

        // Pass 3: 1-to-1 remaining fallback (e.g., anonymous ONNX output names with single remaining tensor)
        val finalUnmatchedDec = decEmbKeys.filter { it !in result }
        val finalUnmatchedEnc = encOutputs.filter { it !in usedEncOutputs }
        if (finalUnmatchedDec.size == 1 && finalUnmatchedEnc.size == 1) {
            result[finalUnmatchedDec[0]] = finalUnmatchedEnc[0]
            usedEncOutputs.add(finalUnmatchedEnc[0])
        }

        return if (result.size == decEmbKeys.size) result else null
    }

    private fun inspectCustomGraph(
        session: OrtSession,
        fileNameHint: String = ""
    ): Pair<CustomOnnxSpec?, String?> {
        val inputMap = session.inputInfo
        val outputMap = session.outputInfo
        if (inputMap.isEmpty() || outputMap.isEmpty()) {
            return null to "ONNX model has missing inputs or outputs."
        }

        val inputTensors = mutableMapOf<String, TensorInfo>()
        for ((name, node) in inputMap) {
            val ti = node.info as? TensorInfo
                ?: return null to "Unsupported non-tensor ONNX input '$name'."
            inputTensors[name] = ti
        }

        if (inputTensors.keys.any {
                val l = it.lowercase()
                l == "image_embeddings" || l == "image_embed" || l == "high_res_feats_0"
            }
        ) {
            return null to "Standalone decoder ONNX detected. Import the full .zip containing both encoder + decoder ONNX files."
        }

        // Locate 4D RGB image input tensor (supports standard names plus single-4D inputs like "src", "img", "input.1")
        val fourDTensors = inputTensors.entries.filter { (_, ti) -> ti.shape.size == 4 }
        val imageEntry = fourDTensors.firstOrNull { (name, ti) ->
            val lower = name.lowercase()
            val s = ti.shape
            !lower.contains("mask") &&
                !lower.contains("embed") &&
                (s[1] == 3L || s[3] == 3L || (s[1] <= 0L && s[3] <= 0L) ||
                    lower.contains("image") || lower.contains("pixel") || lower == "x" ||
                    lower.contains("input") || lower == "src" || lower == "img" || lower == "data")
        } ?: fourDTensors.singleOrNull { (name, _) ->
            val l = name.lowercase()
            !l.contains("mask") && !l.contains("embed")
        } ?: return null to "No 4D RGB image input tensor found. Import a unified .onnx or a .zip encoder+decoder pair."

        val imageName = imageEntry.key
        val imageInfo = imageEntry.value
        if (imageInfo.type != OnnxJavaType.FLOAT &&
            imageInfo.type != OnnxJavaType.FLOAT16 &&
            imageInfo.type != OnnxJavaType.UINT8
        ) {
            return null to "Unsupported image input tensor type: ${imageInfo.type}."
        }
        val imgShape = imageInfo.shape
        val isNchw = !(imgShape[3] == 3L && imgShape[1] != 3L)
        val rawH = if (isNchw) imgShape[2] else imgShape[1]
        val rawW = if (isNchw) imgShape[3] else imgShape[2]
        val isDynamicSpatial = (rawH <= 0L || rawW <= 0L)

        var coordsName: String? = null
        var coordsType: OnnxJavaType? = null
        var labelsName: String? = null
        var labelsType: OnnxJavaType? = null
        var boxesName: String? = null
        var boxesType: OnnxJavaType? = null
        var boxesRank = 0
        var maskInName: String? = null
        var maskInType: OnnxJavaType? = null
        var maskInH = 256
        var maskInW = 256
        var hasMaskName: String? = null
        var hasMaskType: OnnxJavaType? = null
        var hasMaskRank = 1
        var origSizeName: String? = null
        var origSizeType: OnnxJavaType? = null
        var origSizeRank = 1

        val unrecognizedInputs = mutableListOf<String>()
        for ((name, ti) in inputTensors) {
            if (name == imageName) continue
            val lower = name.lowercase()
            when {
                lower in setOf("point_coords", "coords", "points", "input_points") -> {
                    coordsName = name
                    coordsType = ti.type
                }
                lower in setOf("point_labels", "labels", "input_labels") -> {
                    labelsName = name
                    labelsType = ti.type
                }
                lower in setOf("boxes", "box_coords", "bboxes", "input_boxes") -> {
                    boxesName = name
                    boxesType = ti.type
                    boxesRank = ti.shape.size
                }
                lower in setOf("mask_input", "prev_mask", "low_res_mask_input") -> {
                    maskInName = name
                    maskInType = ti.type
                    if (ti.shape.size == 4) {
                        maskInH = if (ti.shape[2] in 16L..2048L) ti.shape[2].toInt() else 256
                        maskInW = if (ti.shape[3] in 16L..2048L) ti.shape[3].toInt() else 256
                    }
                }
                lower == "has_mask_input" -> {
                    hasMaskName = name
                    hasMaskType = ti.type
                    hasMaskRank = ti.shape.size
                }
                lower in setOf("orig_im_size", "im_size", "original_size", "image_size", "orig_size") -> {
                    origSizeName = name
                    origSizeType = ti.type
                    origSizeRank = ti.shape.size
                }
                else -> unrecognizedInputs.add(name)
            }
        }

        if (unrecognizedInputs.isNotEmpty()) {
            return null to "Unsupported ONNX input tensor(s): ${unrecognizedInputs.joinToString(", ")}."
        }

        val hasPromptInputs = coordsName != null || boxesName != null
        val dynDefault = if (hasPromptInputs) 1024 else 512
        val inputH = if (rawH in 16L..2048L) rawH.toInt() else dynDefault
        val inputW = if (rawW in 16L..2048L) rawW.toInt() else dynDefault

        // Locate mask output candidates and optional IoU score output tensor
        val maskCandidates = mutableListOf<Pair<String, Int>>()
        var scoreOutName: String? = null

        for ((name, node) in outputMap) {
            val ti = node.info as? TensorInfo ?: continue
            val shape = ti.shape
            val lower = name.lowercase()
            if ((shape.size == 2 && shape[1] in 1L..8L && (lower.contains("iou") || lower.contains("score"))) ||
                (shape.size == 1 && shape[0] in 1L..8L && (lower.contains("iou") || lower.contains("score")))
            ) {
                if (scoreOutName == null) scoreOutName = name
                continue
            }

            val isValidMaskTensor = when (shape.size) {
                4 -> shape[1] in 1L..16L || shape[3] in 1L..16L || (shape[1] <= 0L && shape[3] <= 0L)
                3 -> shape[0] in 1L..16L || shape[2] in 1L..16L
                2 -> (shape[0] >= 16L || shape[0] <= 0L) && (shape[1] >= 16L || shape[1] <= 0L)
                else -> false
            }
            if (isValidMaskTensor) {
                var priority = 1
                if (lower.contains("mask") || lower.contains("alpha") || lower.contains("matte") || lower.contains("pred")) priority += 5
                if (lower.contains("high_res") || lower == "masks" || lower == "output" || lower == "output_image") priority += 3
                if (shape.size == 4) priority += 2
                maskCandidates.add(name to priority)
            }
        }

        if (maskCandidates.isEmpty()) {
            return null to "Standalone encoder ONNX detected (no mask output tensor). Import the .zip containing both encoder + decoder ONNX files."
        }

        val orderedCandidates = maskCandidates.map { it.first }
        val defaultProfile = CustomOnnxModelAdapter.detectDefaultSingleProfile(
            fileNameHint = fileNameHint,
            hasPromptInputs = hasPromptInputs,
            isNchw = isNchw,
            isDynamicSpatial = isDynamicSpatial,
            inputW = inputW,
            inputH = inputH,
            imageInputType = imageInfo.type,
            outputCount = orderedCandidates.size
        )
        val defaultMaskOut = CustomOnnxModelAdapter.pickOutputHeadName(
            candidates = orderedCandidates,
            profile = defaultProfile,
            defaultHeadMode = defaultProfile.outputHeadMode
        )

        return CustomOnnxSpec(
            imageInputName = imageName,
            imageInputType = imageInfo.type,
            isNchw = isNchw,
            isDynamicSpatial = isDynamicSpatial,
            inputW = inputW,
            inputH = inputH,
            coordsInputName = coordsName,
            coordsInputType = coordsType,
            labelsInputName = labelsName,
            labelsInputType = labelsType,
            boxesInputName = boxesName,
            boxesInputType = boxesType,
            boxesRank = boxesRank,
            maskInputName = maskInName,
            maskInputType = maskInType,
            maskInputH = maskInH,
            maskInputW = maskInW,
            hasMaskInputName = hasMaskName,
            hasMaskInputType = hasMaskType,
            hasMaskInputRank = hasMaskRank,
            origSizeInputName = origSizeName,
            origSizeInputType = origSizeType,
            origSizeRank = origSizeRank,
            maskOutputName = defaultMaskOut,
            maskOutputCandidates = orderedCandidates,
            scoreOutputName = scoreOutName,
            defaultProfile = defaultProfile
        ) to null
    }

    private fun createCoverBitmap(source: Bitmap, w: Int, h: Int): Bitmap {
        if (source.width == w && source.height == h) return source
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawCover(Canvas(out), source, 0f, 0f, w.toFloat(), h.toFloat(), 1f)
        return out
    }

    private fun mapPromptsToCover(
        opts: SamPromptOptions,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): SamPromptOptions {
        if (srcW == dstW && srcH == dstH) return opts
        val sw = srcW.coerceAtLeast(1).toFloat()
        val sh = srcH.coerceAtLeast(1).toFloat()
        val dwF = dstW.toFloat()
        val dhF = dstH.toFloat()
        val scale = max(dwF / sw, dhF / sh)
        val scaledW = sw * scale
        val scaledH = sh * scale
        val offX = (dwF - scaledW) * 0.5f
        val offY = (dhF - scaledH) * 0.5f

        val mappedBoxes = opts.boxes.mapNotNull { b ->
            if (b.size < 4) return@mapNotNull null
            val rawX0 = (b[0] * scaledW + offX) / dwF
            val rawY0 = (b[1] * scaledH + offY) / dhF
            val rawX1 = ((b[0] + b[2]) * scaledW + offX) / dwF
            val rawY1 = ((b[1] + b[3]) * scaledH + offY) / dhF
            if (rawX1 <= 0f || rawX0 >= 1f || rawY1 <= 0f || rawY0 >= 1f) {
                return@mapNotNull null
            }
            val x0 = rawX0.coerceIn(0f, 1f)
            val y0 = rawY0.coerceIn(0f, 1f)
            val x1 = rawX1.coerceIn(0f, 1f)
            val y1 = rawY1.coerceIn(0f, 1f)
            val bw = (x1 - x0).coerceAtLeast(0f)
            val bh = (y1 - y0).coerceAtLeast(0f)
            if (bw > 0.005f && bh > 0.005f) listOf(x0, y0, bw, bh) else null
        }

        val mappedPoints = opts.points.mapNotNull { p ->
            val px = (p.x * scaledW + offX) / dwF
            val py = (p.y * scaledH + offY) / dhF
            if (px in -0.05f..1.05f && py in -0.05f..1.05f) {
                SamPointPrompt(px.coerceIn(0f, 1f), py.coerceIn(0f, 1f), p.label)
            } else {
                null
            }
        }

        return SamPromptOptions(boxes = mappedBoxes, points = mappedPoints)
    }

    private fun sampleRawMaskCover(rawMask: MaskResult, dw: Int, dh: Int): FloatArray {
        val sw = rawMask.width.coerceAtLeast(1)
        val sh = rawMask.height.coerceAtLeast(1)
        if (sw == dw && sh == dh && rawMask.data.size >= dw * dh) return rawMask.data
        val swF = sw.toFloat()
        val shF = sh.toFloat()
        val dwF = dw.toFloat()
        val dhF = dh.toFloat()
        val scale = max(dwF / swF, dhF / shF)
        val drawnW = swF * scale
        val drawnH = shF * scale
        val offX = (dwF - drawnW) * 0.5f
        val offY = (dhF - drawnH) * 0.5f

        val out = FloatArray(dw * dh)
        val src = rawMask.data
        for (dy in 0 until dh) {
            val ny = ((dy + 0.5f - offY) / drawnH).coerceIn(0f, 1f)
            val sy = ny * (sh - 1)
            val y0 = sy.toInt().coerceIn(0, sh - 1)
            val y1 = min(y0 + 1, sh - 1)
            val wy = sy - y0
            val row0 = y0 * sw
            val row1 = y1 * sw
            val outRow = dy * dw

            for (dx in 0 until dw) {
                val nx = ((dx + 0.5f - offX) / drawnW).coerceIn(0f, 1f)
                val sx = nx * (sw - 1)
                val x0 = sx.toInt().coerceIn(0, sw - 1)
                val x1 = min(x0 + 1, sw - 1)
                val wx = sx - x0

                val v00 = src.getOrElse(row0 + x0) { 0f }
                val v10 = src.getOrElse(row0 + x1) { 0f }
                val v01 = src.getOrElse(row1 + x0) { 0f }
                val v11 = src.getOrElse(row1 + x1) { 0f }
                val top = v00 + (v10 - v00) * wx
                val bot = v01 + (v11 - v01) * wx
                out[outRow + dx] = (top + (bot - top) * wy).coerceIn(0f, 1f)
            }
        }
        return out
    }

    /**
     * Tier 1: Dual MediaPipe human segmentation (DeepLab-v3 class 15 + Selfie Multiclass inverted class 0).
     * Uses selfie-prioritized fusion to prevent DeepLab dark-shadow wall bleed while keeping full-body leg support.
     */
    suspend fun getMediaPipeMask(
        source: Bitmap,
        outW: Int,
        outH: Int,
        pins: List<MaskCorrectionPin> = emptyList(),
        tSec: Float = 0f
    ): MaskResult = withContext(Dispatchers.Default) {
        val w = outW.coerceAtLeast(2)
        val h = outH.coerceAtLeast(2)
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            onLog("Tier 1 MediaPipe skipped: invalid or recycled source bitmap.")
            return@withContext MaskResult(w, h, FloatArray(w * h))
        }

        val workBmp = createCoverBitmap(source, w, h)
        val trackedPins = if (pins.isNotEmpty()) {
            MaskPatchTracker.resolveActivePins(pins, workBmp, null, tSec)
        } else {
            emptyList()
        }
        val pinSig = computePinsSignature(trackedPins)

        val srcHash = computeBitmapHash(source)
        maskCache.getMediaPipeMask(srcHash, w, h, pinSig)?.let { cached ->
            if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
            return@withContext cached
        }

        ensureTier1Ready()
        inferMutex.withLock {
            if (source.isRecycled || source.width <= 0 || source.height <= 0) {
                onLog("Tier 1 MediaPipe skipped: source bitmap recycled before inference.")
                if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
                return@withLock MaskResult(w, h, FloatArray(w * h))
            }
            maskCache.getMediaPipeMask(srcHash, w, h, pinSig)?.let { cached ->
                if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
                return@withLock cached
            }

            val startMs = SystemClock.elapsedRealtime()
            val mpImage = BitmapImageBuilder(workBmp).build()
            var dlMask: FloatArray? = null
            var mcMask: FloatArray? = null

            try {
                val dl = deepLabSegmenter
                if (dl != null) {
                    val res = dl.segment(mpImage)
                    val masksOpt = res.confidenceMasks()
                    if (masksOpt.isPresent && masksOpt.get().size > 15) {
                        val personMp = masksOpt.get()[15]
                        val buf = ByteBufferExtractor.extract(personMp)
                            .order(ByteOrder.nativeOrder())
                            .asFloatBuffer()
                        val raw = FloatArray(buf.remaining())
                        buf.get(raw)
                        dlMask = resizeMaskBilinear(raw, personMp.width, personMp.height, w, h)
                    }
                }

                val mc = multiclassSegmenter
                if (mc != null) {
                    val res = mc.segment(mpImage)
                    val masksOpt = res.confidenceMasks()
                    if (masksOpt.isPresent && masksOpt.get().isNotEmpty()) {
                        val bgMp = masksOpt.get()[0]
                        val buf = ByteBufferExtractor.extract(bgMp)
                            .order(ByteOrder.nativeOrder())
                            .asFloatBuffer()
                        val raw = FloatArray(buf.remaining())
                        buf.get(raw)
                        val bgResized = resizeMaskBilinear(raw, bgMp.width, bgMp.height, w, h)
                        for (i in bgResized.indices) {
                            bgResized[i] = (1.0f - bgResized[i]).coerceIn(0f, 1f)
                        }
                        mcMask = bgResized
                    }
                }
            } finally {
                mpImage.close()
            }

            val fused = FloatArray(w * h)
            val anyMask = dlMask != null || mcMask != null
            if (dlMask != null && mcMask != null) {
                for (i in fused.indices) {
                    val d = dlMask[i].coerceIn(0f, 1f)
                    val m = mcMask[i].coerceIn(0f, 1f)
                    fused[i] = when {
                        m >= 0.35f -> (0.25f * d + 0.75f * m).coerceIn(0f, 1f)
                        d >= 0.88f -> (0.55f * d + 0.45f * m).coerceIn(0f, 1f)
                        else -> (0.20f * d + 0.80f * m).coerceIn(0f, 1f)
                    }
                }
            } else if (mcMask != null) {
                for (i in fused.indices) fused[i] = mcMask[i].coerceIn(0f, 1f)
            } else if (dlMask != null) {
                for (i in fused.indices) fused[i] = dlMask[i].coerceIn(0f, 1f)
            }

            val elapsed = SystemClock.elapsedRealtime() - startMs
            var maskRes = if (!anyMask) {
                fused.fill(0f)
                onLog("Tier 1 MediaPipe failed (${w}x${h}): no segmentation model loaded/active (${elapsed}ms)")
                MaskResult(w, h, fused)
            } else {
                onLog("Tier 1 MediaPipe dual fusion (${w}x${h}) completed in ${elapsed}ms")
                MaskResult(w, h, fused)
            }

            if (trackedPins.isNotEmpty()) {
                maskRes = MaskPatchTracker.applyColorAwareRefinement(maskRes, workBmp, trackedPins)
            }
            maskCache.putMediaPipeMask(srcHash, maskRes, pinSig)
            if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
            maskRes
        }
    }

    /**
     * Tier 2 Step 1: EfficientDet-Lite0 zero-click 80-class COCO detector.
     */
    suspend fun detectBoxes(source: Bitmap): List<DetectedBox> = withContext(Dispatchers.Default) {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return@withContext emptyList()
        }
        val srcHash = computeBitmapHash(source)
        maskCache.getBoxes(srcHash)?.let { return@withContext it }

        ensureDetectorReady()
        inferMutex.withLock {
            if (source.isRecycled || source.width <= 0 || source.height <= 0) {
                return@withLock emptyList()
            }
            maskCache.getBoxes(srcHash)?.let { return@withLock it }

            val detector = objectDetector ?: return@withLock emptyList()
            val detInput = source.copy(Bitmap.Config.ARGB_8888, false)
                ?: return@withLock emptyList()
            val mpImage = BitmapImageBuilder(detInput).build()
            try {
                val result = detector.detect(mpImage)
                val imgW = detInput.width.coerceAtLeast(1).toFloat()
                val imgH = detInput.height.coerceAtLeast(1).toFloat()
                val boxes = result.detections().mapNotNull { det ->
                    val cat = det.categories().firstOrNull() ?: return@mapNotNull null
                    val box = det.boundingBox()
                    val nx = (box.left / imgW).coerceIn(0f, 1f)
                    val ny = (box.top / imgH).coerceIn(0f, 1f)
                    val nw = (box.width() / imgW).coerceIn(0f, 1f - nx)
                    val nh = (box.height() / imgH).coerceIn(0f, 1f - ny)
                    DetectedBox(
                        label = cat.categoryName(),
                        score = cat.score(),
                        box = listOf(nx, ny, nw, nh)
                    )
                }
                maskCache.putBoxes(srcHash, boxes)
                boxes
            } finally {
                mpImage.close()
                if (!detInput.isRecycled) detInput.recycle()
            }
        }
    }

    /**
     * Tier 2 Step 2 & 3: Routes dynamically to optional Custom Slot 1 (1-Stage Universal Matte OR 2-Part SAM)
     * or Slot 2 (Video Tracking) with zero-RAM mutual exclusion, falling back seamlessly to
     * Slot 1 on video frames when Slot 2 is empty, or built-in EdgeSAM ONNX -> Tier 1 MediaPipe if empty or on failure.
     */
    suspend fun getSamMask(
        source: Bitmap,
        outW: Int,
        outH: Int,
        promptOpts: SamPromptOptions,
        pins: List<MaskCorrectionPin> = emptyList(),
        tSec: Float = 0f,
        isImage: Boolean = false
    ): MaskResult = withContext(Dispatchers.Default) {
        val w = outW.coerceAtLeast(2)
        val h = outH.coerceAtLeast(2)
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            onLog("Tier 2 EdgeSAM skipped: invalid or recycled source bitmap.")
            return@withContext MaskResult(w, h, FloatArray(w * h))
        }

        val usePhotoSlot = isImage || customVideoModelPath.isNullOrBlank()
        val activeCustomPath = if (usePhotoSlot) customPhotoModelPath else customVideoModelPath
        val activeDecoderPath = if (usePhotoSlot) customPhotoDecoderPath else customVideoDecoderPath
        val activeProfile = if (usePhotoSlot) customPhotoProfile else customVideoProfile
        val customModelSig = computeCustomModelSignature(activeCustomPath, activeDecoderPath, usePhotoSlot)
        val profileSig = activeProfile.signatureHash()
        val rawSourceHash = computeBitmapHash(source)
        val hasExplicitPrompts = promptOpts.boxes.isNotEmpty() || promptOpts.points.isNotEmpty()

        // 1-Stage Direct Matting fast path (BiRefNet-Lite, RMBG-1.4/2.0, IS-Net, U2-Net, MODNet, InSPyReNet):
        // Skips EfficientDet + MediaPipe 128x128 completely and caches base alpha matte per rawSourceHash.
        if (customModelSig != 0 && activeDecoderPath.isNullOrBlank() && activeProfile.isDirectMatting()) {
            val fastMatte = runDirectMattingFastPath(
                source = source,
                rawSourceHash = rawSourceHash,
                customModelSig = customModelSig,
                profileSig = profileSig,
                activeProfile = activeProfile,
                promptOpts = promptOpts,
                hasExplicitPrompts = hasExplicitPrompts,
                pins = pins,
                tSec = tSec,
                outW = w,
                outH = h,
                isImage = isImage
            )
            if (fastMatte != null) return@withContext fastMatte
        }

        val workBmp = createCoverBitmap(source, w, h)
        var needMediaPipeFallback = false

        try {
            var primaryPersonBox: DetectedBox? = null
            val resolvedPrompts = if (!hasExplicitPrompts) {
                val detected = detectBoxes(workBmp)
                val best = detected.maxByOrNull { det ->
                    val bw = det.box.getOrElse(2) { 0f }.coerceAtLeast(0f)
                    val bh = det.box.getOrElse(3) { 0f }.coerceAtLeast(0f)
                    val area = bw * bh
                    val cx = det.box.getOrElse(0) { 0.5f } + bw * 0.5f
                    val cy = det.box.getOrElse(1) { 0.5f } + bh * 0.5f
                    val dx = cx - 0.5f
                    val dy = cy - 0.5f
                    val centerWeight = (1.0f - sqrt(dx * dx + dy * dy)).coerceIn(0.25f, 1.0f)
                    det.score * sqrt(area.coerceAtLeast(0.0001f)) * centerWeight
                }
                primaryPersonBox = best
                if (best != null && best.box.size >= 4) {
                    if (best.label.equals("person", ignoreCase = true)) {
                        deriveMultiPointPersonPrompt(workBmp, best.box)
                    } else {
                        val cx = (best.box[0] + best.box[2] * 0.5f).coerceIn(0f, 1f)
                        val cy = (best.box[1] + best.box[3] * 0.5f).coerceIn(0f, 1f)
                        SamPromptOptions(
                            boxes = listOf(best.box),
                            points = listOf(SamPointPrompt(cx, cy, 1))
                        )
                    }
                } else {
                    deriveAutoPromptFromMask(workBmp)
                }
            } else {
                val mapped = mapPromptsToCover(promptOpts, source.width, source.height, w, h)
                if (mapped.boxes.isNotEmpty() && mapped.boxes[0].size >= 4) {
                    primaryPersonBox = DetectedBox("person", 0.9f, mapped.boxes[0])
                }
                mapped
            }

            // 1. Resolve bidirectional tracked pins for current frame timestamp tSec
            val trackedPins = if (pins.isNotEmpty()) {
                MaskPatchTracker.resolveActivePins(pins, workBmp, primaryPersonBox, tSec)
            } else {
                emptyList()
            }
            val pinSig = computePinsSignature(trackedPins)

            // 2. Inject tracked pins as explicit positive (1) or negative (0) SAM point prompts!
            val extraPoints = trackedPins.map { tp ->
                SamPointPrompt(tp.normX, tp.normY, if (tp.isInclude) 1 else 0)
            }
            val finalPrompts = if (extraPoints.isNotEmpty()) {
                resolvedPrompts.copy(points = resolvedPrompts.points + extraPoints)
            } else {
                resolvedPrompts
            }

            if (finalPrompts.boxes.isEmpty() && finalPrompts.points.isEmpty()) {
                return@withContext MaskResult(w, h, FloatArray(w * h))
            }

            val frameHash = computeBitmapHash(workBmp)
            val promptSig = buildPromptSignature(finalPrompts)
            val samCacheModelSig = if (customModelSig != 0) customModelSig * 31 + profileSig else 0

            if (customModelSig != 0) {
                maskCache.getSamMask(frameHash, w, h, promptSig, pinSig, samCacheModelSig)?.let { cachedCustom ->
                    return@withContext cachedCustom
                }
            } else {
                maskCache.getSamMask(frameHash, w, h, promptSig, pinSig, 0)?.let { cachedMask ->
                    return@withContext cachedMask
                }
            }

            val resultInsideLock: MaskResult? = inferMutex.withLock {
                if (workBmp.isRecycled || workBmp.width <= 0 || workBmp.height <= 0) {
                    onLog("Tier 2 EdgeSAM skipped: source bitmap recycled before inference.")
                    return@withLock MaskResult(w, h, FloatArray(w * h))
                }

                // Attempt Custom Slot first when configured for this media type (Photo vs Video)
                if (customModelSig != 0) {
                    maskCache.getSamMask(frameHash, w, h, promptSig, pinSig, samCacheModelSig)?.let { cachedCustom ->
                        return@withLock cachedCustom
                    }

                    val customSlot = ensureCustomSessionLocked(isImage)
                    if (customSlot != null) {
                        val customStartMs = SystemClock.elapsedRealtime()
                        val currentProfile = if (usePhotoSlot) customPhotoProfile else customVideoProfile
                        val customMask = runCatching {
                            when (customSlot) {
                                is ActiveCustomSlot.Single -> runCustomOnnxMaskLocked(
                                    session = customSlot.session,
                                    spec = customSlot.spec,
                                    profile = currentProfile,
                                    workBmp = workBmp,
                                    finalPrompts = finalPrompts,
                                    trackedPins = trackedPins,
                                    outW = w,
                                    outH = h,
                                    tSec = tSec,
                                    isImage = isImage
                                )
                                is ActiveCustomSlot.Pair -> runCustomPairMaskLocked(
                                    bundle = customSlot.bundle,
                                    profile = currentProfile,
                                    workBmp = workBmp,
                                    frameHash = frameHash,
                                    modelSig = customModelSig,
                                    finalPrompts = finalPrompts,
                                    trackedPins = trackedPins,
                                    outW = w,
                                    outH = h,
                                    tSec = tSec,
                                    isImage = isImage
                                )
                            }
                        }.getOrElse { err ->
                            val slotName = if (usePhotoSlot) "Photo" else "Video"
                            onLog("Custom $slotName inference failed (${err.message}); falling back to built-in EdgeSAM.")
                            initMutex.withLock {
                                if (usePhotoSlot) closeCustomPhotoSessionLocked() else closeCustomVideoSessionLocked()
                            }
                            null
                        }

                        if (customMask != null) {
                            val customElapsed = SystemClock.elapsedRealtime() - customStartMs
                            val slotNum = if (usePhotoSlot) 1 else 2
                            val slotName = if (usePhotoSlot) "Photo" else "Video"
                            onLog("Slot $slotNum Custom $slotName (${w}x${h}) completed in ${customElapsed}ms")
                            var refined = customMask
                            if (trackedPins.isNotEmpty()) {
                                refined = MaskPatchTracker.applyColorAwareRefinement(refined, workBmp, trackedPins)
                            }
                            maskCache.putSamMask(frameHash, promptSig, refined, pinSig, samCacheModelSig)
                            return@withLock refined
                        }
                    }
                }

                // Fallback or default path: Built-in EdgeSAM (modelSignature = 0)
                maskCache.getSamMask(frameHash, w, h, promptSig, pinSig, 0)?.let { cachedMask ->
                    return@withLock cachedMask
                }

                initMutex.withLock {
                    ensureEdgeSamLocked()
                }

                val env = ortEnv
                val enc = samEncoderSession
                val dec = samDecoderSession
                if (env == null || enc == null || dec == null) {
                    onLog("EdgeSAM ONNX sessions unavailable; falling back to Tier 1 mask.")
                    needMediaPipeFallback = true
                    return@withLock null
                }

                val edgeResult = runCatching {
                    runBuiltInEdgeSamLocked(
                        env = env,
                        enc = enc,
                        dec = dec,
                        workBmp = workBmp,
                        frameHash = frameHash,
                        finalPrompts = finalPrompts,
                        trackedPins = trackedPins,
                        promptSig = promptSig,
                        pinSig = pinSig,
                        w = w,
                        h = h
                    )
                }.getOrElse { err ->
                    onLog("Built-in EdgeSAM inference error (${err.message}); falling back to Tier 1 MediaPipe.")
                    null
                }

                if (edgeResult == null) {
                    needMediaPipeFallback = true
                }
                edgeResult
            }

            if (resultInsideLock != null) {
                return@withContext resultInsideLock
            }
        } finally {
            if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
        }

        if (needMediaPipeFallback) {
            return@withContext getMediaPipeMask(source, w, h, pins, tSec)
        }
        MaskResult(w, h, FloatArray(w * h))
    }

    private suspend fun runDirectMattingFastPath(
        source: Bitmap,
        rawSourceHash: Int,
        customModelSig: Int,
        profileSig: Int,
        activeProfile: CustomVisionSlotProfile,
        promptOpts: SamPromptOptions,
        hasExplicitPrompts: Boolean,
        pins: List<MaskCorrectionPin>,
        tSec: Float,
        outW: Int,
        outH: Int,
        isImage: Boolean
    ): MaskResult? {
        var rawMatte = maskCache.getRawAlphaMask(rawSourceHash, customModelSig, profileSig)
        if (rawMatte == null) {
            rawMatte = inferMutex.withLock {
                maskCache.getRawAlphaMask(rawSourceHash, customModelSig, profileSig)?.let { return@withLock it }

                val slot = ensureCustomSessionLocked(isImage) as? ActiveCustomSlot.Single ?: return@withLock null
                if (slot.spec.hasPromptInputs) return@withLock null

                val startMs = SystemClock.elapsedRealtime()
                val baseMaxEdge = 768
                val srcAspect = source.width.toFloat() / source.height.coerceAtLeast(1).toFloat()
                val rawOutW: Int
                val rawOutH: Int
                if (srcAspect >= 1f) {
                    rawOutW = min(source.width, baseMaxEdge).coerceAtLeast(64)
                    rawOutH = (rawOutW / srcAspect).roundToInt().coerceAtLeast(64)
                } else {
                    rawOutH = min(source.height, baseMaxEdge).coerceAtLeast(64)
                    rawOutW = (rawOutH * srcAspect).roundToInt().coerceAtLeast(64)
                }

                val computed = runCatching {
                    runCustomOnnxMaskLocked(
                        session = slot.session,
                        spec = slot.spec,
                        profile = activeProfile,
                        workBmp = source,
                        finalPrompts = SamPromptOptions(),
                        trackedPins = emptyList(),
                        outW = rawOutW,
                        outH = rawOutH,
                        tSec = tSec,
                        isImage = isImage
                    )
                }.getOrElse { err ->
                    val usePhoto = isImage || customVideoModelPath.isNullOrBlank()
                    onLog("Custom 1-stage inference failed (${err.message}); falling back to EdgeSAM.")
                    initMutex.withLock {
                        if (usePhoto) closeCustomPhotoSessionLocked() else closeCustomVideoSessionLocked()
                    }
                    null
                } ?: return@withLock null

                val elapsed = SystemClock.elapsedRealtime() - startMs
                val slotNum = if (isImage || customVideoModelPath.isNullOrBlank()) 1 else 2
                onLog("Slot $slotNum 1-Stage Matte (${rawOutW}x${rawOutH}) completed in ${elapsed}ms")
                maskCache.putRawAlphaMask(rawSourceHash, customModelSig, profileSig, computed)
                computed
            } ?: return null
        }

        val sampledData = sampleRawMaskCover(rawMatte, outW, outH)
        var resultMask = MaskResult(outW, outH, sampledData)

        if (hasExplicitPrompts && promptOpts.boxes.isNotEmpty()) {
            val mapped = mapPromptsToCover(promptOpts, source.width, source.height, outW, outH)
            if (mapped.boxes.isNotEmpty() && mapped.boxes[0].size >= 4) {
                val b = mapped.boxes[0]
                if (b[2] * b[3] < 0.72f) {
                    val pad = 0.06f
                    val x0 = ((b[0] - pad).coerceIn(0f, 1f) * outW).roundToInt().coerceIn(0, outW)
                    val y0 = ((b[1] - pad).coerceIn(0f, 1f) * outH).roundToInt().coerceIn(0, outH)
                    val x1 = ((b[0] + b[2] + pad).coerceIn(0f, 1f) * outW).roundToInt().coerceIn(0, outW)
                    val y1 = ((b[1] + b[3] + pad).coerceIn(0f, 1f) * outH).roundToInt().coerceIn(0, outH)
                    val gated = resultMask.data
                    for (py in 0 until outH) {
                        val row = py * outW
                        if (py < y0 || py >= y1) {
                            for (px in 0 until outW) gated[row + px] = 0f
                        } else {
                            for (px in 0 until outW) {
                                if (px < x0 || px >= x1) gated[row + px] = 0f
                            }
                        }
                    }
                }
            }
        }

        if (pins.isNotEmpty()) {
            val workBmp = createCoverBitmap(source, outW, outH)
            try {
                val trackedPins = MaskPatchTracker.resolveActivePins(pins, workBmp, null, tSec)
                if (trackedPins.isNotEmpty()) {
                    resultMask = MaskPatchTracker.applyColorAwareRefinement(resultMask, workBmp, trackedPins)
                }
            } finally {
                if (workBmp !== source && !workBmp.isRecycled) workBmp.recycle()
            }
        }
        return resultMask
    }

    private fun runBuiltInEdgeSamLocked(
        env: OrtEnvironment,
        enc: OrtSession,
        dec: OrtSession,
        workBmp: Bitmap,
        frameHash: Int,
        finalPrompts: SamPromptOptions,
        trackedPins: List<TrackedPinState>,
        promptSig: Int,
        pinSig: Int,
        w: Int,
        h: Int
    ): MaskResult {
        // Aspect-preserving ResizeLongestSide(1024) + zero-padded tensor dimensions
        val maxSide = max(workBmp.width, workBmp.height).coerceAtLeast(1)
        val scale1024 = 1024f / maxSide.toFloat()
        val validW1024 = (workBmp.width * scale1024).roundToInt().coerceIn(1, 1024)
        val validH1024 = (workBmp.height * scale1024).roundToInt().coerceIn(1, 1024)

        // 3. Run or reuse 1024x1024 EdgeSAM encoder embedding from multi-frame cache
        val embData: FloatArray
        val embShape: LongArray
        val cachedEmb = maskCache.getEmbedding(frameHash)

        if (cachedEmb != null) {
            embData = cachedEmb.data
            embShape = cachedEmb.shape
        } else {
            val bmp1024 = samScaled1024Bmp?.takeIf { !it.isRecycled }
                ?: Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888).also {
                    samScaled1024Bmp = it
                    samScaled1024Canvas = Canvas(it)
                }
            val canvas1024 = samScaled1024Canvas ?: Canvas(bmp1024).also { samScaled1024Canvas = it }
            canvas1024.drawColor(Color.BLACK)
            samSrcRect.set(0, 0, workBmp.width, workBmp.height)
            samDstValidRect1024.set(0, 0, validW1024, validH1024)
            canvas1024.drawBitmap(workBmp, samSrcRect, samDstValidRect1024, samScalePaint)

            val plane = 1024 * 1024
            val pixels = samPixels1024 ?: IntArray(plane).also { samPixels1024 = it }
            bmp1024.getPixels(pixels, 0, 1024, 0, 0, 1024, 1024)

            val tensorData = samTensorData1024 ?: FloatArray(3 * plane).also { samTensorData1024 = it }
            val invR = 1f / 58.395f
            val invG = 1f / 57.12f
            val invB = 1f / 57.375f
            for (py in 0 until 1024) {
                val row = py * 1024
                if (py >= validH1024) {
                    for (pxIdx in 0 until 1024) {
                        val i = row + pxIdx
                        tensorData[i] = 0f
                        tensorData[plane + i] = 0f
                        tensorData[2 * plane + i] = 0f
                    }
                } else {
                    for (pxIdx in 0 until 1024) {
                        val i = row + pxIdx
                        if (pxIdx >= validW1024) {
                            tensorData[i] = 0f
                            tensorData[plane + i] = 0f
                            tensorData[2 * plane + i] = 0f
                        } else {
                            val px = pixels[i]
                            val r = ((px shr 16) and 0xFF).toFloat()
                            val g = ((px shr 8) and 0xFF).toFloat()
                            val b = (px and 0xFF).toFloat()
                            tensorData[i] = (r - 123.675f) * invR
                            tensorData[plane + i] = (g - 116.28f) * invG
                            tensorData[2 * plane + i] = (b - 103.53f) * invB
                        }
                    }
                }
            }

            val encInputName = enc.inputNames.first()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(tensorData), longArrayOf(1, 3, 1024, 1024)).use { inpTensor ->
                enc.run(mapOf(encInputName to inpTensor)).use { encRes ->
                    val outTensor = encRes[0] as OnnxTensor
                    embShape = outTensor.info.shape
                    val fb = outTensor.floatBuffer
                    embData = FloatArray(fb.remaining())
                    fb.get(embData)
                    maskCache.putEmbedding(frameHash, embData, embShape)
                }
            }
        }

        // 4. Map boxes (labels 2.0 top-left, 3.0 bottom-right) & points into valid (validW1024, validH1024) padded space
        val coordsList = mutableListOf<Float>()
        val labelsList = mutableListOf<Float>()

        for (box in finalPrompts.boxes) {
            if (box.size >= 4) {
                val x0 = (box[0].coerceIn(0f, 1f)) * validW1024.toFloat()
                val y0 = (box[1].coerceIn(0f, 1f)) * validH1024.toFloat()
                val x1 = ((box[0] + box[2]).coerceIn(0f, 1f)) * validW1024.toFloat()
                val y1 = ((box[1] + box[3]).coerceIn(0f, 1f)) * validH1024.toFloat()
                coordsList.add(x0); coordsList.add(y0); labelsList.add(2.0f)
                coordsList.add(x1); coordsList.add(y1); labelsList.add(3.0f)
            }
        }
        for (pt in finalPrompts.points) {
            coordsList.add(pt.x.coerceIn(0f, 1f) * validW1024.toFloat())
            coordsList.add(pt.y.coerceIn(0f, 1f) * validH1024.toFloat())
            labelsList.add(pt.label.toFloat())
        }
        if (finalPrompts.boxes.isEmpty() && finalPrompts.points.isNotEmpty()) {
            coordsList.add(0f); coordsList.add(0f); labelsList.add(-1f)
        }

        val numPts = labelsList.size.coerceAtLeast(1)
        val coordsArr = coordsList.toFloatArray()
        val labelsArr = labelsList.toFloatArray()
        val emptyMaskArr = samEmptyMaskInput ?: FloatArray(256 * 256).also { samEmptyMaskInput = it }

        val decInputs = mutableMapOf<String, OnnxTensor>()
        val createdTensors = mutableListOf<OnnxTensor>()
        try {
            for (name in dec.inputNames) {
                val tensor = when (name) {
                    "image_embeddings" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(embData), embShape)
                    "point_coords" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(coordsArr), longArrayOf(1, numPts.toLong(), 2))
                    "point_labels" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(labelsArr), longArrayOf(1, numPts.toLong()))
                    "mask_input" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(emptyMaskArr), longArrayOf(1, 1, 256, 256))
                    "has_mask_input" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(0f)), longArrayOf(1))
                    "orig_im_size" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(h.toFloat(), w.toFloat())), longArrayOf(2))
                    else -> null
                }
                if (tensor != null) {
                    decInputs[name] = tensor
                    createdTensors.add(tensor)
                }
            }

            dec.run(decInputs).use { decRes ->
                var scoresArr: FloatArray? = null
                var maskTensor: OnnxTensor? = null
                for ((idx, entry) in decRes.withIndex()) {
                    val t = entry.value as? OnnxTensor ?: continue
                    val shape = t.info.shape
                    if (shape.size == 2 && shape[0] == 1L && shape[1] in 1L..4L) {
                        val scores = FloatArray(shape[1].toInt())
                        t.floatBuffer.get(scores)
                        scoresArr = scores
                    } else if (shape.size == 4 && maskTensor == null) {
                        maskTensor = t
                    } else if (idx == 0 && maskTensor == null && shape.size == 4) {
                        maskTensor = t
                    }
                }

                val chosenMask = maskTensor ?: (decRes[0] as OnnxTensor)
                val mShape = chosenMask.info.shape // [1, C, MH, MW]
                val numMasks = mShape[1].toInt().coerceAtLeast(1)
                val mh = mShape[2].toInt().coerceAtLeast(1)
                val mw = mShape[3].toInt().coerceAtLeast(1)
                val planeSize = mh * mw

                val fb = chosenMask.floatBuffer
                val allLogits = FloatArray(fb.remaining())
                fb.get(allLogits)

                // If ONNX decoder already cropped/resized via orig_im_size to (w, h), use full mw x mh;
                // otherwise slice only the unpadded [0..mwValid, 0..mhValid] region from the 1024-space logits.
                val alreadyCropped = (mw == w && mh == h)
                val mwValid = if (alreadyCropped) mw else ((mw.toFloat() * validW1024) / 1024f).roundToInt().coerceIn(1, mw)
                val mhValid = if (alreadyCropped) mh else ((mh.toFloat() * validH1024) / 1024f).roundToInt().coerceIn(1, mh)

                val pickedIdx = selectBestWholeObjectMaskIdx(
                    allLogits = allLogits,
                    numMasks = numMasks,
                    mw = mw,
                    mh = mh,
                    mwValid = mwValid,
                    mhValid = mhValid,
                    scores = scoresArr,
                    boxes = finalPrompts.boxes
                )

                val croppedMask = FloatArray(mwValid * mhValid)
                val offset = pickedIdx * planeSize
                for (cy in 0 until mhValid) {
                    val srcRow = offset + cy * mw
                    val dstRow = cy * mwValid
                    for (cx in 0 until mwValid) {
                        val logit = allLogits.getOrElse(srcRow + cx) { -10f }
                        croppedMask[dstRow + cx] = (1.0f / (1.0f + exp(-logit))).coerceIn(0f, 1f)
                    }
                }

                val resized = if (mwValid == w && mhValid == h) {
                    croppedMask
                } else {
                    resizeMaskBilinear(croppedMask, mwValid, mhValid, w, h)
                }
                var maskRes = MaskResult(w, h, resized)

                // 5. Apply local color-aware circle snapping for tiny fingers/sleeves/gap slivers
                if (trackedPins.isNotEmpty()) {
                    maskRes = MaskPatchTracker.applyColorAwareRefinement(maskRes, workBmp, trackedPins)
                }

                maskCache.putSamMask(frameHash, promptSig, maskRes, pinSig, 0)
                return maskRes
            }
        } finally {
            createdTensors.forEach { runCatching { it.close() } }
        }
    }

    private fun runCustomPairMaskLocked(
        bundle: CustomPairBundle,
        profile: CustomVisionSlotProfile,
        workBmp: Bitmap,
        frameHash: Int,
        modelSig: Int,
        finalPrompts: SamPromptOptions,
        trackedPins: List<TrackedPinState>,
        outW: Int,
        outH: Int,
        tSec: Float,
        isImage: Boolean
    ): MaskResult? {
        val env = ortEnv ?: return null
        val encSpec = bundle.encoderSpec
        val decSpec = bundle.decoderSpec

        val isRank3Preprocess = (encSpec.imageRank == 3 && encSpec.isDynamicSpatial)
        val isPreprocess = encSpec.isPreprocessWrapper || isRank3Preprocess
        val (inW, inH) = if (isRank3Preprocess) {
            workBmp.width to workBmp.height
        } else {
            CustomOnnxModelAdapter.resolveTargetInputDims(
                baseW = encSpec.inputW,
                baseH = encSpec.inputH,
                isDynamicSpatial = encSpec.isDynamicSpatial,
                cap = profile.inputSizeCap
            )
        }

        val scale1024 = 1024f / max(workBmp.width, workBmp.height).coerceAtLeast(1).toFloat()
        val (validW, validH) = if (isRank3Preprocess) {
            workBmp.width to workBmp.height
        } else {
            CustomOnnxModelAdapter.computeLetterboxSize(workBmp.width, workBmp.height, inW, inH)
        }
        val promptSpaceW = if (isRank3Preprocess) {
            (workBmp.width * scale1024).roundToInt().coerceIn(1, 1024)
        } else {
            validW
        }
        val promptSpaceH = if (isRank3Preprocess) {
            (workBmp.height * scale1024).roundToInt().coerceIn(1, 1024)
        } else {
            validH
        }

        // 1. Reuse cached encoder output bundle on same frame (e.g., instant Step 3 mask pin tweaks)
        val cachedPair = lastCustomPairEmbedding?.takeIf {
            it.frameHash == frameHash && it.modelSig == modelSig
        }
        val encOutputs: Map<String, Pair<FloatArray, LongArray>> = if (cachedPair != null) {
            cachedPair.outputs
        } else {
            val prepBmp: Bitmap
            val shouldRecyclePrep: Boolean
            if (isRank3Preprocess) {
                prepBmp = workBmp
                shouldRecyclePrep = false
            } else if (inW == 1024 && inH == 1024) {
                val bmp = samScaled1024Bmp?.takeIf { !it.isRecycled }
                    ?: Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888).also {
                        samScaled1024Bmp = it
                        samScaled1024Canvas = Canvas(it)
                    }
                val canvas = samScaled1024Canvas ?: Canvas(bmp).also { samScaled1024Canvas = it }
                canvas.drawColor(Color.BLACK)
                samSrcRect.set(0, 0, workBmp.width, workBmp.height)
                samDstValidRect1024.set(0, 0, validW, validH)
                canvas.drawBitmap(workBmp, samSrcRect, samDstValidRect1024, samScalePaint)
                prepBmp = bmp
                shouldRecyclePrep = false
            } else {
                val bmp = Bitmap.createBitmap(inW, inH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(workBmp, Rect(0, 0, workBmp.width, workBmp.height), Rect(0, 0, validW, validH), samScalePaint)
                prepBmp = bmp
                shouldRecyclePrep = true
            }

            val plane = inW * inH
            val pixels = if (!isRank3Preprocess && inW == 1024 && inH == 1024) {
                samPixels1024 ?: IntArray(plane).also { samPixels1024 = it }
            } else {
                IntArray(plane)
            }
            prepBmp.getPixels(pixels, 0, inW, 0, 0, inW, inH)
            if (shouldRecyclePrep && !prepBmp.isRecycled) prepBmp.recycle()

            val effectiveNorm = CustomOnnxModelAdapter.resolveEffectiveNorm(
                profile = profile,
                defaultNorm = bundle.defaultProfile.normPreset,
                raw255Default = isPreprocess
            )
            val imgTensor = createImageTensor(
                env = env,
                pixels = pixels,
                inW = inW,
                inH = inH,
                validW = validW,
                validH = validH,
                isNchw = encSpec.isNchw,
                type = encSpec.imageInputType,
                rank = encSpec.imageRank,
                normPreset = effectiveNorm,
                raw255Float = isPreprocess && profile.normPreset == CustomNormPreset.AUTO
            )
            val encCreated = mutableListOf<OnnxTensor>(imgTensor)
            val encInputs = mutableMapOf<String, OnnxTensor>(encSpec.imageInputName to imgTensor)
            if (encSpec.origSizeInputName != null && encSpec.origSizeInputType != null) {
                val sizeShape = if (encSpec.origSizeRank == 2) longArrayOf(1, 2) else longArrayOf(2)
                val sTensor = createNumericTensor(env, floatArrayOf(outH.toFloat(), outW.toFloat()), sizeShape, encSpec.origSizeInputType)
                encInputs[encSpec.origSizeInputName] = sTensor
                encCreated.add(sTensor)
            }

            val collected = mutableMapOf<String, Pair<FloatArray, LongArray>>()
            try {
                bundle.encoderSession.run(encInputs).use { encRes ->
                    for (entry in encRes) {
                        val outName = entry.key
                        val t = entry.value as? OnnxTensor ?: continue
                        val arr = extractTensorAsFloatArray(t) ?: continue
                        collected[outName] = arr to t.info.shape
                    }
                }
            } finally {
                encCreated.forEach { runCatching { it.close() } }
            }
            if (collected.isEmpty()) return null
            lastCustomPairEmbedding = CachedCustomPairEmbedding(frameHash, modelSig, collected)
            collected
        }

        // 2. Wire encoder embeddings + prompt coordinates into decoder
        val decInputs = mutableMapOf<String, OnnxTensor>()
        val createdTensors = mutableListOf<OnnxTensor>()
        try {
            for ((decName, ti) in decSpec.embeddingInputs) {
                val encOutName = bundle.encoderToDecoderMap[decName] ?: continue
                val (arr, shape) = encOutputs[encOutName] ?: return null
                val tensor = createNumericTensor(env, arr, shape, ti.type)
                decInputs[decName] = tensor
                createdTensors.add(tensor)
            }

            val coordsList = mutableListOf<Float>()
            val labelsList = mutableListOf<Float>()
            if (decSpec.boxesInputName == null) {
                for (box in finalPrompts.boxes) {
                    if (box.size >= 4) {
                        coordsList.add(box[0].coerceIn(0f, 1f) * promptSpaceW.toFloat())
                        coordsList.add(box[1].coerceIn(0f, 1f) * promptSpaceH.toFloat())
                        labelsList.add(2.0f)
                        coordsList.add((box[0] + box[2]).coerceIn(0f, 1f) * promptSpaceW.toFloat())
                        coordsList.add((box[1] + box[3]).coerceIn(0f, 1f) * promptSpaceH.toFloat())
                        labelsList.add(3.0f)
                    }
                }
            }
            for (pt in finalPrompts.points) {
                coordsList.add(pt.x.coerceIn(0f, 1f) * promptSpaceW.toFloat())
                coordsList.add(pt.y.coerceIn(0f, 1f) * promptSpaceH.toFloat())
                labelsList.add(pt.label.toFloat())
            }
            if (decSpec.boxesInputName == null && finalPrompts.boxes.isEmpty() && finalPrompts.points.isNotEmpty()) {
                coordsList.add(0f); coordsList.add(0f); labelsList.add(-1f)
            }
            if (labelsList.isEmpty()) {
                coordsList.add(promptSpaceW * 0.5f); coordsList.add(promptSpaceH * 0.5f); labelsList.add(1f)
            }

            val numPts = labelsList.size.coerceAtLeast(1)
            if (decSpec.coordsInputName != null && decSpec.coordsInputType != null) {
                val t = createFloatLikeTensor(env, coordsList.toFloatArray(), longArrayOf(1, numPts.toLong(), 2), decSpec.coordsInputType)
                decInputs[decSpec.coordsInputName] = t
                createdTensors.add(t)
            }
            if (decSpec.labelsInputName != null && decSpec.labelsInputType != null) {
                val t = createNumericTensor(env, labelsList.toFloatArray(), longArrayOf(1, numPts.toLong()), decSpec.labelsInputType)
                decInputs[decSpec.labelsInputName] = t
                createdTensors.add(t)
            }
            if (decSpec.boxesInputName != null && decSpec.boxesInputType != null) {
                val boxVals = if (finalPrompts.boxes.isNotEmpty() && finalPrompts.boxes[0].size >= 4) {
                    val b = finalPrompts.boxes[0]
                    floatArrayOf(
                        b[0].coerceIn(0f, 1f) * promptSpaceW.toFloat(),
                        b[1].coerceIn(0f, 1f) * promptSpaceH.toFloat(),
                        (b[0] + b[2]).coerceIn(0f, 1f) * promptSpaceW.toFloat(),
                        (b[1] + b[3]).coerceIn(0f, 1f) * promptSpaceH.toFloat()
                    )
                } else {
                    floatArrayOf(0f, 0f, promptSpaceW.toFloat(), promptSpaceH.toFloat())
                }
                val bShape = if (decSpec.boxesRank == 2) longArrayOf(1, 4) else longArrayOf(1, 1, 4)
                val t = createFloatLikeTensor(env, boxVals, bShape, decSpec.boxesInputType)
                decInputs[decSpec.boxesInputName] = t
                createdTensors.add(t)
            }

            if (decSpec.maskInputName != null && decSpec.maskInputType != null) {
                val mhIn = decSpec.maskInputH
                val mwIn = decSpec.maskInputW
                val canReusePrevVideoMask = !isImage &&
                    trackedPins.isEmpty() &&
                    prevVideoLowResMask != null &&
                    prevVideoOutW == outW &&
                    prevVideoOutH == outH &&
                    prevVideoFrameTimeSec >= 0f &&
                    tSec >= prevVideoFrameTimeSec &&
                    (tSec - prevVideoFrameTimeSec) <= 0.35f

                val maskArr = if (canReusePrevVideoMask) {
                    val prev = prevVideoLowResMask!!
                    if (prevVideoLowResW == mwIn && prevVideoLowResH == mhIn && prev.size == mwIn * mhIn) {
                        prev
                    } else {
                        resizeMaskBilinear(prev, prevVideoLowResW, prevVideoLowResH, mwIn, mhIn)
                    }
                } else {
                    FloatArray(mwIn * mhIn)
                }

                val mTensor = createFloatLikeTensor(env, maskArr, longArrayOf(1, 1, mhIn.toLong(), mwIn.toLong()), decSpec.maskInputType)
                decInputs[decSpec.maskInputName] = mTensor
                createdTensors.add(mTensor)

                if (decSpec.hasMaskInputName != null && decSpec.hasMaskInputType != null) {
                    val flagVal = if (canReusePrevVideoMask) 1f else 0f
                    val flagShape = if (decSpec.hasMaskInputRank == 0) longArrayOf() else longArrayOf(1)
                    val hTensor = createNumericTensor(env, floatArrayOf(flagVal), flagShape, decSpec.hasMaskInputType)
                    decInputs[decSpec.hasMaskInputName] = hTensor
                    createdTensors.add(hTensor)
                }
            } else if (decSpec.hasMaskInputName != null && decSpec.hasMaskInputType != null) {
                val flagShape = if (decSpec.hasMaskInputRank == 0) longArrayOf() else longArrayOf(1)
                val hTensor = createNumericTensor(env, floatArrayOf(0f), flagShape, decSpec.hasMaskInputType)
                decInputs[decSpec.hasMaskInputName] = hTensor
                createdTensors.add(hTensor)
            }

            if (decSpec.origSizeInputName != null && decSpec.origSizeInputType != null) {
                val sizeShape = if (decSpec.origSizeRank == 2) longArrayOf(1, 2) else longArrayOf(2)
                val origH = if (isPreprocess && !isRank3Preprocess) inH.toFloat() else outH.toFloat()
                val origW = if (isPreprocess && !isRank3Preprocess) inW.toFloat() else outW.toFloat()
                val sTensor = createNumericTensor(env, floatArrayOf(origH, origW), sizeShape, decSpec.origSizeInputType)
                decInputs[decSpec.origSizeInputName] = sTensor
                createdTensors.add(sTensor)
            }

            val refGridW = if (isRank3Preprocess) 1024 else inW
            val refGridH = if (isRank3Preprocess) 1024 else inH
            val chosenMaskOut = CustomOnnxModelAdapter.pickOutputHeadName(
                candidates = decSpec.maskOutputCandidates,
                profile = profile,
                defaultHeadMode = bundle.defaultProfile.outputHeadMode
            )
            bundle.decoderSession.run(decInputs).use { decRes ->
                return extractMaskFromOrtResults(
                    results = decRes,
                    maskOutputName = chosenMaskOut,
                    scoreOutputName = decSpec.scoreOutputName,
                    finalPrompts = finalPrompts,
                    validW = promptSpaceW,
                    validH = promptSpaceH,
                    inW = refGridW,
                    inH = refGridH,
                    outW = outW,
                    outH = outH,
                    useAspectPadding = true,
                    persistVideoMask = (!isImage && decSpec.maskInputName != null),
                    tSec = tSec,
                    activationMode = CustomOnnxModelAdapter.resolveEffectiveActivation(profile, bundle.defaultProfile.activationMode),
                    invertMask = profile.invertMask
                )
            }
        } finally {
            createdTensors.forEach { runCatching { it.close() } }
        }
    }

    private fun runCustomOnnxMaskLocked(
        session: OrtSession,
        spec: CustomOnnxSpec,
        profile: CustomVisionSlotProfile,
        workBmp: Bitmap,
        finalPrompts: SamPromptOptions,
        trackedPins: List<TrackedPinState>,
        outW: Int,
        outH: Int,
        tSec: Float,
        isImage: Boolean
    ): MaskResult? {
        val env = ortEnv ?: return null
        val (inW, inH) = CustomOnnxModelAdapter.resolveTargetInputDims(
            baseW = spec.inputW,
            baseH = spec.inputH,
            isDynamicSpatial = spec.isDynamicSpatial,
            cap = profile.inputSizeCap
        )
        val useAspectPadding = true
        val (validW, validH) = CustomOnnxModelAdapter.computeLetterboxSize(workBmp.width, workBmp.height, inW, inH)

        val prepBmp: Bitmap
        val shouldRecyclePrep: Boolean
        if (inW == 1024 && inH == 1024) {
            val bmp = samScaled1024Bmp?.takeIf { !it.isRecycled }
                ?: Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888).also {
                    samScaled1024Bmp = it
                    samScaled1024Canvas = Canvas(it)
                }
            val canvas = samScaled1024Canvas ?: Canvas(bmp).also { samScaled1024Canvas = it }
            canvas.drawColor(Color.BLACK)
            samSrcRect.set(0, 0, workBmp.width, workBmp.height)
            samDstValidRect1024.set(0, 0, validW, validH)
            canvas.drawBitmap(workBmp, samSrcRect, samDstValidRect1024, samScalePaint)
            prepBmp = bmp
            shouldRecyclePrep = false
        } else {
            val bmp = Bitmap.createBitmap(inW, inH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(workBmp, Rect(0, 0, workBmp.width, workBmp.height), Rect(0, 0, validW, validH), samScalePaint)
            prepBmp = bmp
            shouldRecyclePrep = true
        }

        val createdTensors = mutableListOf<OnnxTensor>()
        try {
            val plane = inW * inH
            val pixels = if (inW == 1024 && inH == 1024) {
                samPixels1024 ?: IntArray(plane).also { samPixels1024 = it }
            } else {
                IntArray(plane)
            }
            prepBmp.getPixels(pixels, 0, inW, 0, 0, inW, inH)

            val effectiveNorm = CustomOnnxModelAdapter.resolveEffectiveNorm(
                profile = profile,
                defaultNorm = spec.defaultProfile.normPreset,
                raw255Default = false
            )
            val inputs = mutableMapOf<String, OnnxTensor>()
            val imgTensor = createImageTensor(
                env = env,
                pixels = pixels,
                inW = inW,
                inH = inH,
                validW = validW,
                validH = validH,
                isNchw = spec.isNchw,
                type = spec.imageInputType,
                rank = 4,
                normPreset = effectiveNorm,
                raw255Float = false
            )
            inputs[spec.imageInputName] = imgTensor
            createdTensors.add(imgTensor)

            // Build prompt tensors if model supports SAM-style prompts
            if (spec.coordsInputName != null || spec.labelsInputName != null || spec.boxesInputName != null) {
                val coordsList = mutableListOf<Float>()
                val labelsList = mutableListOf<Float>()

                if (spec.boxesInputName == null) {
                    for (box in finalPrompts.boxes) {
                        if (box.size >= 4) {
                            coordsList.add(box[0].coerceIn(0f, 1f) * validW.toFloat())
                            coordsList.add(box[1].coerceIn(0f, 1f) * validH.toFloat())
                            labelsList.add(2.0f)
                            coordsList.add((box[0] + box[2]).coerceIn(0f, 1f) * validW.toFloat())
                            coordsList.add((box[1] + box[3]).coerceIn(0f, 1f) * validH.toFloat())
                            labelsList.add(3.0f)
                        }
                    }
                }
                for (pt in finalPrompts.points) {
                    coordsList.add(pt.x.coerceIn(0f, 1f) * validW.toFloat())
                    coordsList.add(pt.y.coerceIn(0f, 1f) * validH.toFloat())
                    labelsList.add(pt.label.toFloat())
                }
                if (spec.boxesInputName == null && finalPrompts.boxes.isEmpty() && finalPrompts.points.isNotEmpty()) {
                    coordsList.add(0f); coordsList.add(0f); labelsList.add(-1f)
                }
                if (labelsList.isEmpty()) {
                    coordsList.add(validW * 0.5f); coordsList.add(validH * 0.5f); labelsList.add(1f)
                }

                val numPts = labelsList.size.coerceAtLeast(1)
                if (spec.coordsInputName != null && spec.coordsInputType != null) {
                    val t = createFloatLikeTensor(
                        env = env,
                        values = coordsList.toFloatArray(),
                        shape = longArrayOf(1, numPts.toLong(), 2),
                        type = spec.coordsInputType
                    )
                    inputs[spec.coordsInputName] = t
                    createdTensors.add(t)
                }
                if (spec.labelsInputName != null && spec.labelsInputType != null) {
                    val t = createNumericTensor(
                        env = env,
                        values = labelsList.toFloatArray(),
                        shape = longArrayOf(1, numPts.toLong()),
                        type = spec.labelsInputType
                    )
                    inputs[spec.labelsInputName] = t
                    createdTensors.add(t)
                }
                if (spec.boxesInputName != null && spec.boxesInputType != null) {
                    val boxVals = if (finalPrompts.boxes.isNotEmpty() && finalPrompts.boxes[0].size >= 4) {
                        val b = finalPrompts.boxes[0]
                        floatArrayOf(
                            b[0].coerceIn(0f, 1f) * validW.toFloat(),
                            b[1].coerceIn(0f, 1f) * validH.toFloat(),
                            (b[0] + b[2]).coerceIn(0f, 1f) * validW.toFloat(),
                            (b[1] + b[3]).coerceIn(0f, 1f) * validH.toFloat()
                        )
                    } else {
                        floatArrayOf(0f, 0f, validW.toFloat(), validH.toFloat())
                    }
                    val bShape = if (spec.boxesRank == 2) longArrayOf(1, 4) else longArrayOf(1, 1, 4)
                    val t = createFloatLikeTensor(env, boxVals, bShape, spec.boxesInputType)
                    inputs[spec.boxesInputName] = t
                    createdTensors.add(t)
                }
            }

            if (spec.maskInputName != null && spec.maskInputType != null) {
                val mhIn = spec.maskInputH
                val mwIn = spec.maskInputW
                val canReusePrevVideoMask = !isImage &&
                    trackedPins.isEmpty() &&
                    prevVideoLowResMask != null &&
                    prevVideoOutW == outW &&
                    prevVideoOutH == outH &&
                    prevVideoFrameTimeSec >= 0f &&
                    tSec >= prevVideoFrameTimeSec &&
                    (tSec - prevVideoFrameTimeSec) <= 0.35f

                val maskArr = if (canReusePrevVideoMask) {
                    val prev = prevVideoLowResMask!!
                    if (prevVideoLowResW == mwIn && prevVideoLowResH == mhIn && prev.size == mwIn * mhIn) {
                        prev
                    } else {
                        resizeMaskBilinear(prev, prevVideoLowResW, prevVideoLowResH, mwIn, mhIn)
                    }
                } else {
                    FloatArray(mwIn * mhIn)
                }

                val mTensor = createFloatLikeTensor(
                    env = env,
                    values = maskArr,
                    shape = longArrayOf(1, 1, mhIn.toLong(), mwIn.toLong()),
                    type = spec.maskInputType
                )
                inputs[spec.maskInputName] = mTensor
                createdTensors.add(mTensor)

                if (spec.hasMaskInputName != null && spec.hasMaskInputType != null) {
                    val flagVal = if (canReusePrevVideoMask) 1f else 0f
                    val flagShape = if (spec.hasMaskInputRank == 0) longArrayOf() else longArrayOf(1)
                    val hTensor = createNumericTensor(env, floatArrayOf(flagVal), flagShape, spec.hasMaskInputType)
                    inputs[spec.hasMaskInputName] = hTensor
                    createdTensors.add(hTensor)
                }
            } else if (spec.hasMaskInputName != null && spec.hasMaskInputType != null) {
                val flagShape = if (spec.hasMaskInputRank == 0) longArrayOf() else longArrayOf(1)
                val hTensor = createNumericTensor(env, floatArrayOf(0f), flagShape, spec.hasMaskInputType)
                inputs[spec.hasMaskInputName] = hTensor
                createdTensors.add(hTensor)
            }

            if (spec.origSizeInputName != null && spec.origSizeInputType != null) {
                val sizeShape = if (spec.origSizeRank == 2) longArrayOf(1, 2) else longArrayOf(2)
                val sTensor = createNumericTensor(
                    env = env,
                    values = floatArrayOf(outH.toFloat(), outW.toFloat()),
                    shape = sizeShape,
                    type = spec.origSizeInputType
                )
                inputs[spec.origSizeInputName] = sTensor
                createdTensors.add(sTensor)
            }

            val chosenMaskOut = CustomOnnxModelAdapter.pickOutputHeadName(
                candidates = spec.maskOutputCandidates,
                profile = profile,
                defaultHeadMode = spec.defaultProfile.outputHeadMode
            )

            session.run(inputs).use { results ->
                return extractMaskFromOrtResults(
                    results = results,
                    maskOutputName = chosenMaskOut,
                    scoreOutputName = spec.scoreOutputName,
                    finalPrompts = finalPrompts,
                    validW = validW,
                    validH = validH,
                    inW = inW,
                    inH = inH,
                    outW = outW,
                    outH = outH,
                    useAspectPadding = useAspectPadding,
                    persistVideoMask = (!isImage && spec.maskInputName != null),
                    tSec = tSec,
                    activationMode = CustomOnnxModelAdapter.resolveEffectiveActivation(profile, spec.defaultProfile.activationMode),
                    invertMask = profile.invertMask
                )
            }
        } finally {
            createdTensors.forEach { runCatching { it.close() } }
            if (shouldRecyclePrep && !prepBmp.isRecycled) prepBmp.recycle()
        }
    }

    private fun extractMaskFromOrtResults(
        results: OrtSession.Result,
        maskOutputName: String,
        scoreOutputName: String?,
        finalPrompts: SamPromptOptions,
        validW: Int,
        validH: Int,
        inW: Int,
        inH: Int,
        outW: Int,
        outH: Int,
        useAspectPadding: Boolean,
        persistVideoMask: Boolean,
        tSec: Float,
        activationMode: CustomActivationMode = CustomActivationMode.AUTO,
        invertMask: Boolean = false
    ): MaskResult? {
        val outRaw = results.get(maskOutputName).orElse(null) as? OnnxTensor
            ?: (results[0] as? OnnxTensor)
            ?: return null

        var scoresArr: FloatArray? = null
        if (scoreOutputName != null) {
            val scTensor = results.get(scoreOutputName).orElse(null) as? OnnxTensor
            if (scTensor != null) {
                scoresArr = extractTensorAsFloatArray(scTensor)
            }
        }

        val outShape = outRaw.info.shape
        val numMasks: Int
        val mh: Int
        val mw: Int
        when (outShape.size) {
            4 -> {
                if (outShape[3] <= 16L && outShape[1] > 16L) {
                    numMasks = outShape[3].toInt().coerceAtLeast(1)
                    mh = outShape[1].toInt().coerceAtLeast(1)
                    mw = outShape[2].toInt().coerceAtLeast(1)
                } else {
                    numMasks = outShape[1].toInt().coerceAtLeast(1)
                    mh = outShape[2].toInt().coerceAtLeast(1)
                    mw = outShape[3].toInt().coerceAtLeast(1)
                }
            }
            3 -> {
                numMasks = outShape[0].toInt().coerceAtLeast(1)
                mh = outShape[1].toInt().coerceAtLeast(1)
                mw = outShape[2].toInt().coerceAtLeast(1)
            }
            2 -> {
                numMasks = 1
                mh = outShape[0].toInt().coerceAtLeast(1)
                mw = outShape[1].toInt().coerceAtLeast(1)
            }
            else -> return null
        }

        val rawFloats = extractTensorAsFloatArray(outRaw) ?: return null
        val planeSize = mh * mw
        if (rawFloats.size < planeSize) return null

        val alreadyOutputSize = (mw == outW && mh == outH && validW == inW && validH == inH)
        val mwValid = if (alreadyOutputSize || !useAspectPadding) {
            mw
        } else {
            ((mw.toFloat() * validW) / inW.coerceAtLeast(1).toFloat()).roundToInt().coerceIn(1, mw)
        }
        val mhValid = if (alreadyOutputSize || !useAspectPadding) {
            mh
        } else {
            ((mh.toFloat() * validH) / inH.coerceAtLeast(1).toFloat()).roundToInt().coerceIn(1, mh)
        }

        val treatAsLogits = when (activationMode) {
            CustomActivationMode.FORCE_SIGMOID -> true
            CustomActivationMode.ALREADY_PROBABILITY -> false
            CustomActivationMode.AUTO -> CustomOnnxModelAdapter.shouldTreatAsLogits(rawFloats, planeSize)
        }

        val pickedIdx = if (numMasks > 1) {
            if (treatAsLogits) {
                selectBestWholeObjectMaskIdx(
                    allLogits = rawFloats,
                    numMasks = numMasks,
                    mw = mw,
                    mh = mh,
                    mwValid = mwValid,
                    mhValid = mhValid,
                    scores = scoresArr,
                    boxes = finalPrompts.boxes
                )
            } else {
                scoresArr?.indices?.maxByOrNull { scoresArr[it] }?.coerceIn(0, numMasks - 1) ?: 0
            }
        } else {
            0
        }

        val croppedProb = FloatArray(mwValid * mhValid)
        val offset = pickedIdx * planeSize
        for (cy in 0 until mhValid) {
            val srcRow = offset + cy * mw
            val dstRow = cy * mwValid
            for (cx in 0 until mwValid) {
                val v = rawFloats.getOrElse(srcRow + cx) { -10f }
                val prob = if (treatAsLogits) {
                    (1.0f / (1.0f + exp(-v))).coerceIn(0f, 1f)
                } else {
                    v.coerceIn(0f, 1f)
                }
                croppedProb[dstRow + cx] = if (invertMask) (1.0f - prob) else prob
            }
        }

        if (persistVideoMask && treatAsLogits) {
            val lowResCopy = FloatArray(planeSize)
            System.arraycopy(rawFloats, offset, lowResCopy, 0, min(planeSize, rawFloats.size - offset))
            prevVideoLowResMask = lowResCopy
            prevVideoLowResW = mw
            prevVideoLowResH = mh
            prevVideoFrameTimeSec = tSec
            prevVideoOutW = outW
            prevVideoOutH = outH
        }

        val finalData = if (mwValid == outW && mhValid == outH) {
            croppedProb
        } else {
            resizeMaskBilinear(croppedProb, mwValid, mhValid, outW, outH)
        }
        return MaskResult(outW, outH, finalData)
    }

    private fun createImageTensor(
        env: OrtEnvironment,
        pixels: IntArray,
        inW: Int,
        inH: Int,
        validW: Int,
        validH: Int,
        isNchw: Boolean,
        type: OnnxJavaType,
        rank: Int = 4,
        normPreset: CustomNormPreset = CustomNormPreset.IMAGENET,
        raw255Float: Boolean = false
    ): OnnxTensor {
        val plane = inW * inH
        val shape = if (rank == 3) {
            if (isNchw) longArrayOf(3, inH.toLong(), inW.toLong()) else longArrayOf(inH.toLong(), inW.toLong(), 3)
        } else {
            if (isNchw) longArrayOf(1, 3, inH.toLong(), inW.toLong()) else longArrayOf(1, inH.toLong(), inW.toLong(), 3)
        }

        if (type == OnnxJavaType.UINT8) {
            val bb = ByteBuffer.allocateDirect(3 * plane).order(ByteOrder.nativeOrder())
            if (isNchw) {
                val arr = ByteArray(3 * plane)
                for (py in 0 until inH) {
                    val row = py * inW
                    val validY = py < validH
                    for (pxIdx in 0 until inW) {
                        val i = row + pxIdx
                        if (validY && pxIdx < validW) {
                            val px = pixels[i]
                            arr[i] = ((px shr 16) and 0xFF).toByte()
                            arr[plane + i] = ((px shr 8) and 0xFF).toByte()
                            arr[2 * plane + i] = (px and 0xFF).toByte()
                        }
                    }
                }
                bb.put(arr)
            } else {
                val arr = ByteArray(3 * plane)
                for (py in 0 until inH) {
                    val row = py * inW
                    val validY = py < validH
                    for (pxIdx in 0 until inW) {
                        val i = row + pxIdx
                        if (validY && pxIdx < validW) {
                            val px = pixels[i]
                            val base = i * 3
                            arr[base] = ((px shr 16) and 0xFF).toByte()
                            arr[base + 1] = ((px shr 8) and 0xFF).toByte()
                            arr[base + 2] = (px and 0xFF).toByte()
                        }
                    }
                }
                bb.put(arr)
            }
            bb.rewind()
            return OnnxTensor.createTensor(env, bb, shape, OnnxJavaType.UINT8)
        }

        val effectivePreset = if (raw255Float) CustomNormPreset.SAM_RAW_255 else normPreset
        val floatData = if (rank == 4 && !raw255Float && effectivePreset == CustomNormPreset.IMAGENET &&
            isNchw && inW == 1024 && inH == 1024 && type == OnnxJavaType.FLOAT
        ) {
            samTensorData1024 ?: FloatArray(3 * plane).also { samTensorData1024 = it }
        } else {
            FloatArray(3 * plane)
        }

        val constants = CustomOnnxModelAdapter.normConstants(effectivePreset, raw255Float)
        val meanR = constants[0]
        val meanG = constants[1]
        val meanB = constants[2]
        val invR = constants[3]
        val invG = constants[4]
        val invB = constants[5]

        if (isNchw) {
            for (py in 0 until inH) {
                val row = py * inW
                if (py >= validH) {
                    for (pxIdx in 0 until inW) {
                        val i = row + pxIdx
                        floatData[i] = 0f
                        floatData[plane + i] = 0f
                        floatData[2 * plane + i] = 0f
                    }
                } else {
                    for (pxIdx in 0 until inW) {
                        val i = row + pxIdx
                        if (pxIdx >= validW) {
                            floatData[i] = 0f
                            floatData[plane + i] = 0f
                            floatData[2 * plane + i] = 0f
                        } else {
                            val px = pixels[i]
                            val r = ((px shr 16) and 0xFF).toFloat()
                            val g = ((px shr 8) and 0xFF).toFloat()
                            val b = (px and 0xFF).toFloat()
                            floatData[i] = (r - meanR) * invR
                            floatData[plane + i] = (g - meanG) * invG
                            floatData[2 * plane + i] = (b - meanB) * invB
                        }
                    }
                }
            }
        } else {
            for (py in 0 until inH) {
                val row = py * inW
                val validY = py < validH
                for (pxIdx in 0 until inW) {
                    val i = row + pxIdx
                    val base = i * 3
                    if (!validY || pxIdx >= validW) {
                        floatData[base] = 0f
                        floatData[base + 1] = 0f
                        floatData[base + 2] = 0f
                    } else {
                        val px = pixels[i]
                        val r = ((px shr 16) and 0xFF).toFloat()
                        val g = ((px shr 8) and 0xFF).toFloat()
                        val b = (px and 0xFF).toFloat()
                        floatData[base] = (r - meanR) * invR
                        floatData[base + 1] = (g - meanG) * invG
                        floatData[base + 2] = (b - meanB) * invB
                    }
                }
            }
        }

        return createFloatLikeTensor(env, floatData, shape, type)
    }

    private fun createFloatLikeTensor(
        env: OrtEnvironment,
        values: FloatArray,
        shape: LongArray,
        type: OnnxJavaType
    ): OnnxTensor {
        return if (type == OnnxJavaType.FLOAT16) {
            val sb = ByteBuffer.allocateDirect(values.size * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer()
            for (v in values) {
                sb.put(floatToFloat16(v))
            }
            sb.rewind()
            OnnxTensor.createTensor(env, sb, shape, OnnxJavaType.FLOAT16)
        } else {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
        }
    }

    private fun createNumericTensor(
        env: OrtEnvironment,
        values: FloatArray,
        shape: LongArray,
        type: OnnxJavaType
    ): OnnxTensor {
        return when (type) {
            OnnxJavaType.INT64 -> {
                val arr = LongArray(values.size) { values[it].roundToInt().toLong() }
                OnnxTensor.createTensor(env, LongBuffer.wrap(arr), shape)
            }
            OnnxJavaType.INT32 -> {
                val arr = IntArray(values.size) { values[it].roundToInt() }
                OnnxTensor.createTensor(env, IntBuffer.wrap(arr), shape)
            }
            OnnxJavaType.BOOL -> {
                val arr = BooleanArray(values.size) { values[it] != 0f }
                OnnxTensor.createTensor(env, arr)
            }
            OnnxJavaType.FLOAT16 -> createFloatLikeTensor(env, values, shape, OnnxJavaType.FLOAT16)
            else -> OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
        }
    }

    private fun extractTensorAsFloatArray(tensor: OnnxTensor): FloatArray? {
        return when (tensor.info.type) {
            OnnxJavaType.UINT8 -> {
                val bb = tensor.byteBuffer ?: return null
                val out = FloatArray(bb.remaining())
                var idx = 0
                while (bb.hasRemaining()) {
                    out[idx++] = (bb.get().toInt() and 0xFF) / 255f
                }
                out
            }
            OnnxJavaType.FLOAT16 -> {
                val sb = tensor.shortBuffer
                    ?: tensor.byteBuffer?.order(ByteOrder.nativeOrder())?.asShortBuffer()
                    ?: return null
                val out = FloatArray(sb.remaining())
                var idx = 0
                while (sb.hasRemaining()) {
                    out[idx++] = CustomOnnxModelAdapter.float16ToFloat(sb.get())
                }
                out
            }
            else -> {
                val fb = tensor.floatBuffer ?: return null
                val out = FloatArray(fb.remaining())
                fb.get(out)
                out
            }
        }
    }

    private fun floatToFloat16(value: Float): Short = CustomOnnxModelAdapter.floatToFloat16(value)

    private fun computeCustomModelSignature(path: String?, decoderPath: String?, isPhotoSlot: Boolean): Int {
        if (path.isNullOrBlank()) return 0
        val file = File(path)
        if (!file.exists()) return 0
        var h = if (isPhotoSlot) 101 else 203
        h = h * 31 + path.hashCode()
        h = h * 31 + file.length().hashCode()
        h = h * 31 + file.lastModified().hashCode()
        if (!decoderPath.isNullOrBlank()) {
            val decFile = File(decoderPath)
            if (!decFile.exists()) return 0
            h = h * 31 + decoderPath.hashCode()
            h = h * 31 + decFile.length().hashCode()
            h = h * 31 + decFile.lastModified().hashCode()
        }
        return if (h == 0) 1 else h
    }

    /**
     * Ranks EdgeSAM's candidate decoder masks [0..numMasks-1] by IoU score combined with prompt-box
     * coverage consistency, preventing small sub-part masks (e.g., face-only or half-head),
     * oversized wall-fill masks (>90% fill), or spills.
     */
    private fun selectBestWholeObjectMaskIdx(
        allLogits: FloatArray,
        numMasks: Int,
        mw: Int,
        mh: Int,
        mwValid: Int,
        mhValid: Int,
        scores: FloatArray?,
        boxes: List<List<Float>>
    ): Int {
        if (numMasks <= 1) return 0
        val defaultIdx = scores?.indices?.maxByOrNull { scores[it] }?.coerceIn(0, numMasks - 1) ?: 0
        if (boxes.isEmpty() || boxes[0].size < 4) return defaultIdx

        val box = boxes[0]
        val bx0 = (box[0].coerceIn(0f, 1f) * mwValid).roundToInt().coerceIn(0, mwValid - 1)
        val by0 = (box[1].coerceIn(0f, 1f) * mhValid).roundToInt().coerceIn(0, mhValid - 1)
        val bx1 = ((box[0] + box[2]).coerceIn(0f, 1f) * mwValid).roundToInt().coerceIn(bx0 + 1, mwValid)
        val by1 = ((box[1] + box[3]).coerceIn(0f, 1f) * mhValid).roundToInt().coerceIn(by0 + 1, mhValid)
        val boxArea = ((bx1 - bx0) * (by1 - by0)).coerceAtLeast(1)

        val padX = ((bx1 - bx0) * 0.10f).roundToInt().coerceAtLeast(1)
        val padY = ((by1 - by0) * 0.10f).roundToInt().coerceAtLeast(1)
        val ex0 = (bx0 - padX).coerceAtLeast(0)
        val ey0 = (by0 - padY).coerceAtLeast(0)
        val ex1 = (bx1 + padX).coerceAtMost(mwValid)
        val ey1 = (by1 + padY).coerceAtMost(mhValid)

        val maxScore = scores?.maxOrNull() ?: 1.0f
        var bestIdx = defaultIdx
        var bestRank = -1e9f
        val planeSize = mw * mh

        for (k in 0 until numMasks) {
            val baseScore = scores?.getOrNull(k) ?: 0.5f
            val offset = k * planeSize
            var inBoxFg = 0
            var totalFg = 0
            var outBoxFg = 0

            for (cy in 0 until mhValid) {
                val rowOff = offset + cy * mw
                val inY = cy in by0 until by1
                val inExY = cy in ey0 until ey1
                for (cx in 0 until mwValid) {
                    if (allLogits.getOrElse(rowOff + cx) { -10f } > 0f) {
                        totalFg++
                        if (inY && cx in bx0 until bx1) {
                            inBoxFg++
                        } else if (!(inExY && cx in ex0 until ex1)) {
                            outBoxFg++
                        }
                    }
                }
            }

            val boxFill = inBoxFg.toFloat() / boxArea.toFloat()
            val outSpill = if (totalFg > 0) outBoxFg.toFloat() / totalFg.toFloat() else 0f
            var rank = baseScore
            if (boxFill < 0.22f && baseScore >= maxScore - 0.18f) {
                rank -= 0.35f
            } else if (baseScore >= maxScore - 0.15f) {
                rank += 0.12f * min(boxFill, 0.72f)
            }
            if (boxFill > 0.90f) {
                rank -= (boxFill - 0.90f) * 1.4f
            }
            if (outSpill > 0.45f) {
                rank -= 0.25f
            }
            if (rank > bestRank) {
                bestRank = rank
                bestIdx = k
            }
        }
        return bestIdx.coerceIn(0, numMasks - 1)
    }

    /**
     * Derives spread positive interior anchors (head, torso, left/right quartiles) and outer background
     * negative anchors inside a detected "person" box so EdgeSAM captures full hair, face, and clothes.
     */
    private suspend fun deriveMultiPointPersonPrompt(source: Bitmap, box: List<Float>): SamPromptOptions {
        val probeW = 128
        val probeH = 128
        val probe = getMediaPipeMask(source, probeW, probeH)

        val bx = box[0].coerceIn(0f, 1f)
        val by = box[1].coerceIn(0f, 1f)
        val bw = box[2].coerceIn(0.02f, 1f - bx)
        val bh = box[3].coerceIn(0.02f, 1f - by)

        val x0 = (bx * probeW).roundToInt().coerceIn(0, probeW - 1)
        val y0 = (by * probeH).roundToInt().coerceIn(0, probeH - 1)
        val x1 = ((bx + bw) * probeW).roundToInt().coerceIn(x0 + 1, probeW)
        val y1 = ((by + bh) * probeH).roundToInt().coerceIn(y0 + 1, probeH)

        val bandSpan = (y1 - y0).coerceAtLeast(3)
        val yCut1 = y0 + (bandSpan * 0.33f).roundToInt()
        val yCut2 = y0 + (bandSpan * 0.66f).roundToInt()
        val midX = (x0 + x1) / 2

        fun bandCentroid(rx0: Int, rx1: Int, ry0: Int, ry1: Int): SamPointPrompt? {
            var sx = 0f
            var sy = 0f
            var cnt = 0
            for (y in ry0 until ry1) {
                val row = y * probeW
                for (x in rx0 until rx1) {
                    if (probe.data[row + x] >= 0.65f) {
                        sx += x
                        sy += y
                        cnt++
                    }
                }
            }
            return if (cnt >= 6) {
                SamPointPrompt(
                    (sx / cnt / probeW).coerceIn(0f, 1f),
                    (sy / cnt / probeH).coerceIn(0f, 1f),
                    1
                )
            } else {
                null
            }
        }

        val pts = mutableListOf<SamPointPrompt>()
        bandCentroid(x0, x1, y0, yCut1)?.let { pts.add(it) }
        bandCentroid(x0, x1, yCut1, yCut2)?.let { pts.add(it) }
        bandCentroid(x0, midX, yCut2, y1)?.let { pts.add(it) }
        bandCentroid(midX, x1, yCut2, y1)?.let { pts.add(it) }

        if (pts.isEmpty()) {
            val cx = (bx + bw * 0.5f).coerceIn(0f, 1f)
            pts.add(SamPointPrompt(cx, (by + bh * 0.25f).coerceIn(0f, 1f), 1))
            pts.add(SamPointPrompt(cx, (by + bh * 0.50f).coerceIn(0f, 1f), 1))
            pts.add(SamPointPrompt(cx, (by + bh * 0.72f).coerceIn(0f, 1f), 1))
        }

        // Add negative anchors in upper outer corners only where strictly low foreground confidence (< 0.15)
        val negLeftX = ((bx - 0.06f).coerceIn(0.02f, 0.98f))
        val negRightX = ((bx + bw + 0.06f).coerceIn(0.02f, 0.98f))
        val negY = (by + bh * 0.15f).coerceIn(0.04f, 0.45f)
        val nyIdx = (negY * probeH).roundToInt().coerceIn(0, probeH - 1) * probeW
        if (bx > 0.08f && probe.data[nyIdx + (negLeftX * probeW).roundToInt().coerceIn(0, probeW - 1)] < 0.15f) {
            pts.add(SamPointPrompt(negLeftX, negY, 0))
        }
        if (bx + bw < 0.92f && probe.data[nyIdx + (negRightX * probeW).roundToInt().coerceIn(0, probeW - 1)] < 0.15f) {
            pts.add(SamPointPrompt(negRightX, negY, 0))
        }

        return SamPromptOptions(boxes = listOf(listOf(bx, by, bw, bh)), points = pts)
    }

    private suspend fun deriveAutoPromptFromMask(source: Bitmap): SamPromptOptions {
        val probeW = 128
        val probeH = 128
        val probe = getMediaPipeMask(source, probeW, probeH)
        var minX = probeW
        var minY = probeH
        var maxX = -1
        var maxY = -1
        var sumX = 0f
        var sumY = 0f
        var count = 0

        for (y in 0 until probeH) {
            val row = y * probeW
            for (x in 0 until probeW) {
                if (probe.data[row + x] >= 0.45f) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }

        return if (count >= 16 && maxX > minX && maxY > minY) {
            val bx = (minX.toFloat() / probeW).coerceIn(0f, 1f)
            val by = (minY.toFloat() / probeH).coerceIn(0f, 1f)
            val bw = ((maxX - minX + 1).toFloat() / probeW).coerceIn(0.02f, 1f - bx)
            val bh = ((maxY - minY + 1).toFloat() / probeH).coerceIn(0.02f, 1f - by)
            val cx = (sumX / count / probeW).coerceIn(0f, 1f)
            val cy = (sumY / count / probeH).coerceIn(0f, 1f)
            val pts = mutableListOf(SamPointPrompt(cx, cy, 1))
            if (bh >= 0.30f) {
                pts.add(SamPointPrompt(cx, (by + bh * 0.25f).coerceIn(0f, 1f), 1))
                pts.add(SamPointPrompt(cx, (by + bh * 0.72f).coerceIn(0f, 1f), 1))
            }
            SamPromptOptions(
                boxes = listOf(listOf(bx, by, bw, bh)),
                points = pts
            )
        } else {
            SamPromptOptions(points = listOf(SamPointPrompt(0.5f, 0.5f, 1)))
        }
    }

    fun applyMaskToCutout(
        source: Bitmap,
        mask: MaskResult,
        feather: Float = 0.45f,
        hardEdge: Boolean = false,
        threshold: Float = 0.5f,
        preserveSoftAlpha: Boolean = false
    ): Bitmap {
        val w = mask.width
        val h = mask.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawCover(canvas, source, 0f, 0f, w.toFloat(), h.toFloat(), 1f)

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        val data = mask.data
        val denom = max(0.05f, 1f - feather)

        for (i in pixels.indices) {
            val conf = data.getOrElse(i) { 0f }
            val alpha = when {
                hardEdge || feather <= 0f -> if (conf >= threshold) 1f else 0f
                preserveSoftAlpha -> if (conf <= 0.015f) 0f else conf.coerceIn(0f, 1f)
                else -> if (conf > feather) min(1f, (conf - feather) / denom) else 0f
            }
            val a = (255f * alpha).roundToInt().coerceIn(0, 255)
            pixels[i] = (pixels[i] and 0x00FFFFFF) or (a shl 24)
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    fun drawCover(
        canvas: Canvas,
        media: Bitmap,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        zoom: Float = 1f
    ) {
        if (media.isRecycled || media.width <= 0 || media.height <= 0 || w <= 0f || h <= 0f) return
        val mw = media.width.coerceAtLeast(1).toFloat()
        val mh = media.height.coerceAtLeast(1).toFloat()
        val scale = max(w / mw, h / mh) * zoom
        val dw = mw * scale
        val dh = mh * scale
        val left = x + (w - dw) / 2f
        val top = y + (h - dh) / 2f
        canvas.save()
        canvas.clipRect(x, y, x + w, y + h)
        canvas.drawBitmap(
            media,
            null,
            android.graphics.RectF(left, top, left + dw, top + dh),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
        canvas.restore()
    }

    fun chromaKey(
        source: Bitmap,
        outW: Int,
        outH: Int,
        targetR: Int = 0,
        targetG: Int = 200,
        targetB: Int = 0,
        tolerance: Float = 90f,
        feather: Float = 35f
    ): Bitmap {
        val w = outW.coerceAtLeast(2)
        val h = outH.coerceAtLeast(2)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawCover(Canvas(out), source, 0f, 0f, w.toFloat(), h.toFloat(), 1f)

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        val safeFeather = max(1f, feather)

        for (i in pixels.indices) {
            val px = pixels[i]
            val a = (px ushr 24) and 0xFF
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val dr = (r - targetR).toFloat()
            val dg = (g - targetG).toFloat()
            val db = (b - targetB).toFloat()
            val dist = sqrt(dr * dr + dg * dg + db * db)
            val newA = when {
                dist < tolerance -> 0
                dist < tolerance + safeFeather -> (a * ((dist - tolerance) / safeFeather)).roundToInt().coerceIn(0, 255)
                else -> a
            }
            pixels[i] = (px and 0x00FFFFFF) or (newA shl 24)
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun resizeMaskBilinear(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        if (sw == dw && sh == dh && src.size >= sw * sh) return src
        if (sw <= 0 || sh <= 0 || src.isEmpty()) return FloatArray(dw * dh)
        val out = FloatArray(dw * dh)
        val xRatio = if (dw > 1) (sw - 1).toFloat() / (dw - 1) else 0f
        val yRatio = if (dh > 1) (sh - 1).toFloat() / (dh - 1) else 0f

        for (y in 0 until dh) {
            val gy = y * yRatio
            val y0 = gy.toInt().coerceIn(0, sh - 1)
            val y1 = min(y0 + 1, sh - 1)
            val dy = gy - y0
            val row0 = y0 * sw
            val row1 = y1 * sw
            val outRow = y * dw

            for (x in 0 until dw) {
                val gx = x * xRatio
                val x0 = gx.toInt().coerceIn(0, sw - 1)
                val x1 = min(x0 + 1, sw - 1)
                val dx = gx - x0

                val v00 = src.getOrElse(row0 + x0) { 0f }
                val v10 = src.getOrElse(row0 + x1) { 0f }
                val v01 = src.getOrElse(row1 + x0) { 0f }
                val v11 = src.getOrElse(row1 + x1) { 0f }
                val top = v00 + (v10 - v00) * dx
                val bot = v01 + (v11 - v01) * dx
                out[outRow + x] = (top + (bot - top) * dy).coerceIn(0f, 1f)
            }
        }
        return out
    }

    private fun computePinsSignature(trackedPins: List<TrackedPinState>): Int {
        if (trackedPins.isEmpty()) return 0
        var h = 19
        for (p in trackedPins) {
            h = h * 31 + p.pinId.hashCode()
            h = h * 31 + (p.normX * 1000f).roundToInt()
            h = h * 31 + (p.normY * 1000f).roundToInt()
            h = h * 31 + (p.radiusNorm * 1000f).roundToInt()
            h = h * 31 + if (p.isInclude) 1 else 0
        }
        return h
    }

    private fun buildPromptSignature(opts: SamPromptOptions): Int {
        var h = 17
        for (box in opts.boxes) {
            for (v in box) {
                h = h * 31 + (v * 1000f).roundToInt()
            }
        }
        for (pt in opts.points) {
            h = h * 31 + (pt.x * 1000f).roundToInt()
            h = h * 31 + (pt.y * 1000f).roundToInt()
            h = h * 31 + pt.label
        }
        return h
    }

    private fun computeBitmapHash(bmp: Bitmap): Int {
        val sample = Bitmap.createScaledBitmap(bmp, 32, 32, false)
        val px = IntArray(1024)
        sample.getPixels(px, 0, 32, 0, 0, 32, 32)
        if (sample !== bmp) sample.recycle()
        var h = bmp.width * 31 + bmp.height
        for (p in px) h = h * 31 + p
        return h
    }

    fun clearMasksOnly() {
        maskCache.clearMasksOnly()
    }

    fun clearCaches() {
        lastCustomPairEmbedding = null
        resetTemporalVideoStateLocked()
        maskCache.clear()
    }

    fun release() {
        runCatching { deepLabSegmenter?.close() }
        runCatching { multiclassSegmenter?.close() }
        runCatching { objectDetector?.close() }
        runCatching { samEncoderSession?.close() }
        runCatching { samDecoderSession?.close() }
        runCatching { customPhotoSession?.close() }
        runCatching { customPhotoPairBundle?.encoderSession?.close() }
        runCatching { customPhotoPairBundle?.decoderSession?.close() }
        runCatching { customVideoSession?.close() }
        runCatching { customVideoPairBundle?.encoderSession?.close() }
        runCatching { customVideoPairBundle?.decoderSession?.close() }
        runCatching {
            if (samScaled1024Bmp?.isRecycled == false) samScaled1024Bmp?.recycle()
        }
        deepLabSegmenter = null
        multiclassSegmenter = null
        objectDetector = null
        samEncoderSession = null
        samDecoderSession = null
        customPhotoSession = null
        customPhotoSpec = null
        customPhotoPairBundle = null
        customVideoSession = null
        customVideoSpec = null
        customVideoPairBundle = null
        lastCustomPairEmbedding = null
        resetTemporalVideoStateLocked()
        samScaled1024Bmp = null
        samScaled1024Canvas = null
        samPixels1024 = null
        samTensorData1024 = null
        samEmptyMaskInput = null
        maskCache.clear()
    }

    companion object {
        const val MODEL_DEEPLAB = "deeplab_v3.tflite"
        const val MODEL_SELFIE_MULTICLASS = "selfie_multiclass_256x256.tflite"
        const val MODEL_EFFICIENTDET = "efficientdet_lite0.tflite"
        const val MODEL_EDGE_SAM_ENCODER = "edge_sam_3x_encoder.onnx"
        const val MODEL_EDGE_SAM_DECODER = "edge_sam_3x_decoder.onnx"
    }
}

