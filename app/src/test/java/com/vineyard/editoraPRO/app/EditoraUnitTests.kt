package com.vineyard.editoraPRO.app

import com.vineyard.editoraPRO.app.data.model.CustomActivationMode
import com.vineyard.editoraPRO.app.data.model.CustomInputSizeCap
import com.vineyard.editoraPRO.app.data.model.CustomModelFamily
import com.vineyard.editoraPRO.app.data.model.CustomNormPreset
import com.vineyard.editoraPRO.app.data.model.CustomOutputHeadMode
import com.vineyard.editoraPRO.app.data.model.CustomVisionSlotProfile
import com.vineyard.editoraPRO.app.data.model.ProviderMode
import com.vineyard.editoraPRO.app.data.model.Stage2PlanResult
import com.vineyard.editoraPRO.app.data.model.ThinkingLevel
import com.vineyard.editoraPRO.app.data.remote.GeminiClient
import com.vineyard.editoraPRO.app.domain.media.BeatDetector
import com.vineyard.editoraPRO.app.domain.vision.CustomOnnxModelAdapter
import com.vineyard.editoraPRO.app.security.SecurityGuard
import com.vineyard.editoraPRO.app.ui.StagePromptFactory
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EditoraUnitTests {

    @Test
    fun `all 5 ML models exist on disk in src main assets`() {
        val candidates = listOf(File("src/main/assets"), File("app/src/main/assets"))
        val assetsDir = candidates.firstOrNull { it.exists() && it.isDirectory }
        assertTrue("Assets directory should exist", assetsDir != null)
        val required = listOf(
            "deeplab_v3.tflite",
            "selfie_multiclass_256x256.tflite",
            "efficientdet_lite0.tflite",
            "edge_sam_3x_encoder.onnx",
            "edge_sam_3x_decoder.onnx"
        )
        required.forEach { name ->
            val file = File(assetsDir, name)
            assertTrue("Missing ML asset $name at ${file.absolutePath}", file.exists())
            assertTrue("ML asset $name is too small (${file.length()} bytes)", file.length() > 100_000L)
        }
    }

    @Test
    fun `security guard decodes obfuscated endpoints accurately`() {
        assertEquals("lunar-tag", SecurityGuard.getVertexProject())
        assertEquals("global", SecurityGuard.getVertexLocation())
        assertEquals(
            "https://aiplatform.googleapis.com/v1/projects/lunar-tag/locations/global/publishers/google/models",
            SecurityGuard.getVertexBaseUrl()
        )
        assertEquals(
            "https://generativelanguage.googleapis.com",
            SecurityGuard.getAiStudioBaseUrl()
        )
    }

    @Test
    fun `gemini client parses JSON and CODE sections accurately`() {
        val client = GeminiClient()
        val raw = """
            [LOG] Step 1 analyzing beats
            ===JSON_RESULT===
            {"aspectWidth":9,"aspectHeight":16,"totalDurationSec":12.5,"editPlan":[]}
            ===CODE_RESULT===
            ```javascript
            async function init(clips) {}
            async function renderFrame(ctx, width, height, t, duration, clips) {
              ctx.fillStyle = '#000';
              ctx.fillRect(0, 0, width, height);
            }
            ```
        """.trimIndent()

        val parsed = client.parseJsonAndCodeResult(raw, "renderPipelineCode")
        val plan = client.decodeJson(parsed.rawJson, Stage2PlanResult())
        assertEquals(9, plan.aspectWidth)
        assertEquals(16, plan.aspectHeight)
        assertEquals(12.5, plan.totalDurationSec, 0.01)
        assertTrue(parsed.code.contains("async function renderFrame"))
        assertTrue(!parsed.code.contains("```"))
    }

    @Test
    fun `stage prompt builders retain critical runtime contract`() {
        val stage1 = StagePromptFactory.buildStage1Prompt(
            isYoutube = false,
            youtubeUrl = "",
            refDurationSec = 10f,
            sceneCuts = listOf(1.2, 4.5),
            beatsSec = listOf(0.5, 1.0, 1.5)
        )
        assertTrue(stage1.contains("runtime.runShader"))
        assertTrue(stage1.contains("===JSON_RESULT==="))
        assertTrue(stage1.contains("===CODE_RESULT==="))
        assertTrue(stage1.contains("edgesam"))

        val stage2 = StagePromptFactory.buildStage2NoRefPrompt(
            extraNotes = "Create an anime style piano animation",
            clips = emptyList(),
            customAudioName = "",
            customAudioDurationSec = 0f,
            customAudioBeats = emptyList()
        )
        assertTrue(stage2.contains("Create an anime style piano animation"))
        assertTrue(stage2.contains("renderFrame"))
    }

    @Test
    fun `provider mode and thinking level wire mappings are reversible`() {
        assertEquals(ProviderMode.VERTEX_AI, ProviderMode.fromStorage("vertex"))
        assertEquals(ProviderMode.AI_STUDIO, ProviderMode.fromStorage("aistudio"))
        ThinkingLevel.entries.forEach { level ->
            assertEquals(level, ThinkingLevel.fromWire(level.wireValue))
        }
    }

    @Test
    fun `beat detector skips silent buffers cleanly`() {
        val silent = com.vineyard.editoraPRO.app.data.model.PcmAudioBuffer(
            samples = FloatArray(48000) { 0f },
            sampleRate = 48000,
            channels = 1,
            durationSec = 1.0f
        )
        assertTrue(BeatDetector.detectAudioBeats(silent).isEmpty())
    }

    @Test
    fun `custom ONNX adapter converts float to float16 and back accurately`() {
        val testValues = floatArrayOf(0.0f, 1.0f, -1.0f, 0.5f, -0.5f, 12.34f, -56.78f, 0.001f)
        for (v in testValues) {
            val half = CustomOnnxModelAdapter.floatToFloat16(v)
            val restored = CustomOnnxModelAdapter.float16ToFloat(half)
            assertEquals(v, restored, 0.01f)
        }
    }

    @Test
    fun `normalization presets compute correct constants`() {
        val imageNet = CustomOnnxModelAdapter.normConstants(CustomNormPreset.IMAGENET)
        assertEquals(123.675f, imageNet[0], 0.001f)
        assertEquals(116.28f, imageNet[1], 0.001f)
        assertEquals(103.53f, imageNet[2], 0.001f)
        assertEquals(1f / 58.395f, imageNet[3], 0.0001f)

        val centeredHalf = CustomOnnxModelAdapter.normConstants(CustomNormPreset.CENTERED_HALF)
        assertEquals(127.5f, centeredHalf[0], 0.001f)
        assertEquals(1f / 255f, centeredHalf[3], 0.0001f)

        val centeredOne = CustomOnnxModelAdapter.normConstants(CustomNormPreset.CENTERED_ONE)
        assertEquals(127.5f, centeredOne[0], 0.001f)
        assertEquals(1f / 127.5f, centeredOne[3], 0.0001f)

        val zeroToOne = CustomOnnxModelAdapter.normConstants(CustomNormPreset.ZERO_TO_ONE)
        assertEquals(0f, zeroToOne[0], 0.001f)
        assertEquals(1f / 255f, zeroToOne[3], 0.0001f)
    }

    @Test
    fun `letterbox computation preserves aspect ratio without distortion`() {
        val (w1, h1) = CustomOnnxModelAdapter.computeLetterboxSize(
            srcW = 720,
            srcH = 1080,
            dstW = 512,
            dstH = 512
        )
        assertEquals(341, w1)
        assertEquals(512, h1)

        val (w2, h2) = CustomOnnxModelAdapter.computeLetterboxSize(
            srcW = 1920,
            srcH = 1080,
            dstW = 1024,
            dstH = 1024
        )
        assertEquals(1024, w2)
        assertEquals(576, h2)
    }

    @Test
    fun `logits detection accurately identifies unbounded vs probability tensors`() {
        val logits = floatArrayOf(-2.5f, 0.0f, 4.8f, -0.1f)
        assertTrue(CustomOnnxModelAdapter.shouldTreatAsLogits(logits, logits.size))

        val probabilities = floatArrayOf(0.0f, 0.12f, 0.65f, 1.0f)
        assertFalse(CustomOnnxModelAdapter.shouldTreatAsLogits(probabilities, probabilities.size))
    }

    @Test
    fun `custom slot profile serialization is lossless`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val profile = CustomVisionSlotProfile(
            family = CustomModelFamily.DIRECT_MATTE_1STAGE,
            normPreset = CustomNormPreset.CENTERED_HALF,
            outputHeadMode = CustomOutputHeadMode.FIRST_HEAD,
            activationMode = CustomActivationMode.ALREADY_PROBABILITY,
            inputSizeCap = CustomInputSizeCap.RES_512,
            invertMask = false,
            detectedSummary = "RMBG-1.4 • NCHW 1024x1024 • -0.5..0.5"
        )

        val serialized = json.encodeToString(profile)
        val deserialized = json.decodeFromString<CustomVisionSlotProfile>(serialized)

        assertEquals(profile.family, deserialized.family)
        assertEquals(profile.normPreset, deserialized.normPreset)
        assertEquals(profile.outputHeadMode, deserialized.outputHeadMode)
        assertEquals(profile.activationMode, deserialized.activationMode)
        assertEquals(profile.inputSizeCap, deserialized.inputSizeCap)
        assertEquals(profile.invertMask, deserialized.invertMask)
        assertEquals(profile.detectedSummary, deserialized.detectedSummary)
        assertEquals(profile.signatureHash(), deserialized.signatureHash())
    }
}