package com.vineyard.editoraPRO.app.domain.vision

import com.vineyard.editoraPRO.app.data.model.DetectedBox
import kotlin.math.roundToInt

data class CachedSamEmbedding(
    val data: FloatArray,
    val shape: LongArray
)

/**
 * Thread-safe multi-frame LRU cache for SmartSegmenter:
 * - Caches EfficientDet box lists, bfloat16-compressed EdgeSAM encoder embeddings, and quantized 8-bit masks
 *   so slow-motion, forward-reverse ramps, scrubbing, and re-exports avoid redundant ONNX/TFLite runs.
 * - Also caches resolution-independent 1-stage raw alpha mattes keyed by (sourceHash, modelSignature, profileSignature)
 *   so 1-stage custom models execute only once per photo regardless of JS output draw sizes.
 * - Stores masks internally as compact ByteArrays (4x smaller than FloatArrays) and embeddings as bfloat16
 *   ShortArrays (2x smaller than FloatArrays) to hold more keyframes safely on heap.
 * - Incorporates dynamic pinSignature so user mask touch-up pins invalidate only affected frames.
 * - Incorporates modelSignature so built-in EdgeSAM, Custom Photo Detail, and Custom Video Tracking masks
 *   never collide even on identical frames or during fallback.
 */
class MaskCacheManager(
    private val maxEmbeddings: Int = 16,
    private val maxSamMasks: Int = 64,
    private val maxMediaPipeMasks: Int = 36,
    private val maxBoxes: Int = 96,
    private val maxRawMasks: Int = 24
) {
    private data class MaskKey(
        val frameHash: Int,
        val width: Int,
        val height: Int,
        val promptSignature: Int,
        val pinSignature: Int = 0,
        val modelSignature: Int = 0
    )

    private data class RawMaskKey(
        val sourceHash: Int,
        val modelSignature: Int,
        val profileSignature: Int
    )

    private data class CompactMask(
        val width: Int,
        val height: Int,
        val bytes: ByteArray
    )

    private data class CompactEmbedding(
        val bf16: ShortArray,
        val shape: LongArray
    )

    private val lock = Any()

    private val effectiveMaxEmbeddings: Int = run {
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        when {
            maxHeapMb <= 256L -> minOf(maxEmbeddings, 8)
            maxHeapMb <= 384L -> minOf(maxEmbeddings, 12)
            else -> maxEmbeddings
        }.coerceAtLeast(1)
    }

    private val embeddingCache = object : LinkedHashMap<Int, CompactEmbedding>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, CompactEmbedding>?): Boolean {
            return size > effectiveMaxEmbeddings
        }
    }

    private val samMaskCache = object : LinkedHashMap<MaskKey, CompactMask>(96, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MaskKey, CompactMask>?): Boolean {
            return size > maxSamMasks
        }
    }

    private val mediaPipeMaskCache = object : LinkedHashMap<MaskKey, CompactMask>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MaskKey, CompactMask>?): Boolean {
            return size > maxMediaPipeMasks
        }
    }

    private val boxesCache = object : LinkedHashMap<Int, List<DetectedBox>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<DetectedBox>>?): Boolean {
            return size > maxBoxes
        }
    }

    private val rawAlphaCache = object : LinkedHashMap<RawMaskKey, CompactMask>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RawMaskKey, CompactMask>?): Boolean {
            return size > maxRawMasks
        }
    }

    fun getMediaPipeMask(frameHash: Int, width: Int, height: Int, pinSignature: Int = 0): MaskResult? {
        val key = MaskKey(frameHash, width, height, 0, pinSignature, 0)
        val compact = synchronized(lock) { mediaPipeMaskCache[key] } ?: return null
        return expandMask(compact)
    }

    fun putMediaPipeMask(frameHash: Int, mask: MaskResult, pinSignature: Int = 0) {
        val compact = compressMask(mask) ?: return
        val key = MaskKey(frameHash, mask.width, mask.height, 0, pinSignature, 0)
        synchronized(lock) {
            mediaPipeMaskCache[key] = compact
        }
    }

    fun getBoxes(frameHash: Int): List<DetectedBox>? = synchronized(lock) {
        boxesCache[frameHash]
    }

    fun putBoxes(frameHash: Int, boxes: List<DetectedBox>) {
        val snapshot = boxes.toList()
        synchronized(lock) {
            boxesCache[frameHash] = snapshot
        }
    }

    fun getEmbedding(frameHash: Int): CachedSamEmbedding? {
        val compact = synchronized(lock) { embeddingCache[frameHash] } ?: return null
        return expandEmbedding(compact)
    }

    fun putEmbedding(frameHash: Int, data: FloatArray, shape: LongArray) {
        val entry = compressEmbedding(data, shape)
        synchronized(lock) {
            embeddingCache[frameHash] = entry
        }
    }

    fun getRawAlphaMask(
        sourceHash: Int,
        modelSignature: Int,
        profileSignature: Int
    ): MaskResult? {
        val key = RawMaskKey(sourceHash, modelSignature, profileSignature)
        val compact = synchronized(lock) { rawAlphaCache[key] } ?: return null
        return expandMask(compact)
    }

    fun putRawAlphaMask(
        sourceHash: Int,
        modelSignature: Int,
        profileSignature: Int,
        mask: MaskResult
    ) {
        val compact = compressMask(mask) ?: return
        val key = RawMaskKey(sourceHash, modelSignature, profileSignature)
        synchronized(lock) {
            rawAlphaCache[key] = compact
        }
    }

    fun getSamMask(
        frameHash: Int,
        width: Int,
        height: Int,
        promptSignature: Int,
        pinSignature: Int = 0,
        modelSignature: Int = 0
    ): MaskResult? {
        val key = MaskKey(frameHash, width, height, promptSignature, pinSignature, modelSignature)
        val compact = synchronized(lock) { samMaskCache[key] } ?: return null
        return expandMask(compact)
    }

    fun putSamMask(
        frameHash: Int,
        promptSignature: Int,
        mask: MaskResult,
        pinSignature: Int = 0,
        modelSignature: Int = 0
    ) {
        val compact = compressMask(mask) ?: return
        val key = MaskKey(frameHash, mask.width, mask.height, promptSignature, pinSignature, modelSignature)
        synchronized(lock) {
            samMaskCache[key] = compact
        }
    }

    /**
     * Clears cached mask bitmaps only, while preserving heavy 1024x1024 EdgeSAM embeddings,
     * 1-stage base raw alpha mattes, and detection boxes. Makes single-frame interactive mask
     * pin updates take ~20-40ms instead of re-running ONNX!
     */
    fun clearMasksOnly() {
        synchronized(lock) {
            samMaskCache.clear()
            mediaPipeMaskCache.clear()
        }
    }

    /**
     * Clears only SAM masks, embeddings, and custom raw mattes when custom models are imported,
     * removed, or calibrated, keeping EfficientDet box detections and MediaPipe masks intact.
     */
    fun clearSamCaches() {
        synchronized(lock) {
            embeddingCache.clear()
            samMaskCache.clear()
            rawAlphaCache.clear()
        }
    }

    fun clear() {
        synchronized(lock) {
            embeddingCache.clear()
            samMaskCache.clear()
            mediaPipeMaskCache.clear()
            boxesCache.clear()
            rawAlphaCache.clear()
        }
    }

    private fun compressEmbedding(data: FloatArray, shape: LongArray): CompactEmbedding {
        val bf16 = ShortArray(data.size)
        for (i in data.indices) {
            val bits = java.lang.Float.floatToRawIntBits(data[i])
            val rounded = if ((bits and 0x7F800000) >= 0x7F000000) {
                bits
            } else {
                bits + 0x7FFF + ((bits ushr 16) and 1)
            }
            bf16[i] = (rounded ushr 16).toShort()
        }
        return CompactEmbedding(bf16, shape.copyOf())
    }

    private fun expandEmbedding(compact: CompactEmbedding): CachedSamEmbedding {
        val out = FloatArray(compact.bf16.size)
        val src = compact.bf16
        for (i in src.indices) {
            out[i] = java.lang.Float.intBitsToFloat((src[i].toInt() and 0xFFFF) shl 16)
        }
        return CachedSamEmbedding(data = out, shape = compact.shape.copyOf())
    }

    private fun compressMask(mask: MaskResult): CompactMask? {
        val total = mask.width * mask.height
        if (mask.width <= 0 || mask.height <= 0 || mask.data.size < total) return null
        val bytes = ByteArray(total)
        val src = mask.data
        for (i in 0 until total) {
            val q = (src[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            bytes[i] = q.toByte()
        }
        return CompactMask(mask.width, mask.height, bytes)
    }

    private fun expandMask(compact: CompactMask): MaskResult {
        val total = compact.width * compact.height
        val out = FloatArray(total)
        val bytes = compact.bytes
        val inv = 1f / 255f
        for (i in 0 until total) {
            out[i] = (bytes[i].toInt() and 0xFF) * inv
        }
        return MaskResult(compact.width, compact.height, out)
    }
}