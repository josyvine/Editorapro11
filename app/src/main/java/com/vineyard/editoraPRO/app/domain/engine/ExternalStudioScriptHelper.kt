package com.vineyard.editoraPRO.app.domain.engine

import com.vineyard.editoraPRO.app.data.model.ClipAsset
import com.vineyard.editoraPRO.app.data.model.ClipTrackingReport
import com.vineyard.editoraPRO.app.data.model.ImageExportFormat
import com.vineyard.editoraPRO.app.data.model.OutputMode
import com.vineyard.editoraPRO.app.data.model.Stage2PlanResult
import com.vineyard.editoraPRO.app.data.model.TrackingExportFormatter
import com.vineyard.editoraPRO.app.data.remote.GeminiClient
import com.vineyard.editoraPRO.app.data.remote.GeminiPrompts
import com.vineyard.editoraPRO.app.ui.StagePromptFactory
import kotlin.math.max

data class ParsedExternalScript(
    val plan: Stage2PlanResult,
    val code: String,
    val instruction: String = ""
)

/**
 * Generates self-contained app SDK prompt packs for external Google AI Studio Web sessions
 * and parses imported edit scripts cleanly offline (zero API calls).
 * Supports both Video Mode (MP4) and Image Mode (still image in original PNG/JPEG format)
 * with optional QR user instruction bundle generation for script sharing.
 */
object ExternalStudioScriptHelper {

    fun buildAiStudioWebPack(
        userPrompt: String,
        clips: List<ClipAsset>,
        refLoadedInApp: Boolean,
        refHasAudio: Boolean = refLoadedInApp,
        refName: String,
        refDurationSec: Float,
        refWidth: Int,
        refHeight: Int,
        refBeats: List<Double>,
        refSceneCuts: List<Double>,
        customAudioName: String,
        customAudioDurationSec: Float,
        customAudioBeats: List<Double>,
        refTracking: ClipTrackingReport? = null,
        userClipTracking: List<ClipTrackingReport> = emptyList(),
        outputMode: OutputMode = OutputMode.VIDEO,
        imageFormat: ImageExportFormat = ImageExportFormat.PNG,
        includeQrInstructions: Boolean = false
    ): String {
        val clipManifest = if (clips.isEmpty()) {
            listOf(
                "NOTE: 0 user media clips pre-loaded in app yet.",
                "- If the user attaches files directly in Google AI Studio Web, map them strictly as `clips[0]`..`clips[N-1]` in the order attached.",
                "- DYNAMIC CLIPS-SAFE GUARD: Always write defensive code inside `init(clips)` and `renderFrame(..., clips)`:",
                "  `const mainClip = (Array.isArray(clips) && clips.length > 0) ? (clips.find(c => !c.isImage) || clips[0]) : null;`",
                "  If `clips.length === 0` or a clip frame returns null, fall back gracefully to procedural Canvas2D/Shader visuals rather than crashing on `undefined.width`!"
            ).joinToString("\n")
        } else {
            clips.mapIndexed { idx, c ->
                val kind = if (c.isImage) "IMAGE" else "VIDEO"
                val dur = if (c.isImage) "still" else "${"%.2f".format(c.durationSec)}s"
                val audioNote = if (c.hasAudio) "hasAudio=true (${"%.2f".format(c.effectiveAudioDurationSec)}s)" else "hasAudio=false"
                "  clipIndex=$idx | name=\"${c.name}\" | type=$kind | size=${c.width}x${c.height} | dur=$dur | $audioNote"
            }.joinToString("\n")
        }

        val clipSummariesJson = StagePromptFactory.buildClipSummariesJson(clips)

        val refBlock = if (refLoadedInApp) {
            listOfNotNull(
                "REFERENCE VIDEO TELEMETRY (loaded in app: \"$refName\", ${refWidth}x${refHeight}, ${"%.2f".format(refDurationSec)}s, hasAudio=$refHasAudio):",
                if (refSceneCuts.isNotEmpty()) "  Detected visual cuts (sec): $refSceneCuts" else null,
                if (refBeats.isNotEmpty()) "  Detected audio beats (sec): $refBeats" else null,
                if (refHasAudio) {
                    "  Note: Reference Video audio IS the PRIMARY DEFAULT SOUNDTRACK for this edit (automatically supplied by the app even when user images or user video clips are uploaded and visually trimmed in `editPlan`). Leave `runtime.setAudioBuffer(...)` UNCALLED to play the full Reference Audio! Only call `await runtime.extractReferenceAudioRange(startSec, endSec)` + `runtime.setAudioBuffer(ab)` if the user explicitly asks to trim the Reference Video/audio. Do NOT extract user clip audio (`clips[idx]`) or synthesize `OfflineAudioContext` audio unless the user prompt EXPLICITLY asks to replace Reference Audio with user clip audio!"
                } else {
                    "  Note: The Reference Video loaded in app has NO playable audio track (`hasAudio=false`)."
                }
            ).joinToString("\n")
        } else {
            listOf(
                "REFERENCE VIDEO NOTE:",
                "- If I attached a Reference Video here in Google AI Studio Web, analyze it A-to-Z (exact duration, aspect ratio, every visual cut, beat timing, transitions, blur direction, shaders, color grading, overlays, and whether foreground cutouts are needed).",
                "- If NO Reference Video is attached, build the edit purely from my User Media and User Prompt."
            ).joinToString("\n")
        }

        val audioBlock = if (outputMode == OutputMode.IMAGE) {
            "AUDIO: None (Still Image Mode — skip audio extraction and synthesis)."
        } else {
            val hasCustomAudio = customAudioDurationSec > 0.05f
            val hasActiveRefAudio = refLoadedInApp && refHasAudio
            val customHeader = if (hasCustomAudio) {
                "CUSTOM AUDIO ATTACHED IN APP (PRIMARY TRACK): \"$customAudioName\" (${"%.2f".format(customAudioDurationSec)}s, unlimited duration), beats(sec)=$customAudioBeats\n\n"
            } else {
                ""
            }
            val priorityRules = when {
                hasCustomAudio -> listOf(
                    "  1. CUSTOM AUDIO IS PRIMARY: Leave `runtime.setAudioBuffer(...)` UNCALLED to use the full uncut Custom Audio track automatically.",
                    "  2. TRIMMING CUSTOM AUDIO: If the user prompt asks to trim/cut Custom Audio to `[startSec, endSec]`, extract `const ab = await runtime.extractCustomAudioRange(startSec, endSec);` and call `if (ab) runtime.setAudioBuffer(ab);`.",
                    "  3. USER CLIP AUDIO OVERRIDE ONLY IF EXPLICITLY REQUESTED: Do NOT extract `clips[idx]` audio or synthesize `OfflineAudioContext` audio over Custom Audio unless the user prompt EXPLICITLY asks to replace Custom Audio with a user video clip's own audio!"
                )
                hasActiveRefAudio -> listOf(
                    "  1. REFERENCE VIDEO AUDIO IS PRIMARY (DEFAULT): Leave `runtime.setAudioBuffer(...)` UNCALLED so the app automatically supplies the Step 1 Reference Video's audio — even when user images OR user video clips (`hasAudio=true`) are uploaded and visually trimmed in `editPlan`!",
                    "  2. TRIMMING REFERENCE AUDIO: ONLY if the user prompt asks to trim/cut the Reference Video or its audio to `[startSec, endSec]`, extract `const ab = await runtime.extractReferenceAudioRange(startSec, endSec);` and call `if (ab) runtime.setAudioBuffer(ab);`.",
                    "  3. USER CLIP AUDIO ONLY IF EXPLICITLY REQUESTED: ONLY call `await runtime.extractAudioRange(clips[idx], startSec, endSec)` + `runtime.setAudioBuffer(ab)` if the user prompt EXPLICITLY asks to use/keep a user video clip's own audio instead of the Reference Video's audio (or asks to mute/replace reference audio)! NEVER extract user clip audio just because a user video was visually cut/trimmed in `editPlan`, and NEVER overwrite Reference Video audio with `OfflineAudioContext` synth audio!"
                )
                else -> listOf(
                    "  1. USER VIDEO CLIP AUDIO TRIMMING: When trimming a user video clip `[inSec, outSec]` with its original audio (`hasAudio=true`), extract the matching `[inSec, outSec]` range via `const ab = await runtime.extractAudioRange(clips[idx], inSec, outSec);` and call `if (ab) runtime.setAudioBuffer(ab);` so audio matches the trimmed visuals 1:1 (you can apply short fade-in/fade-out via `OfflineAudioContext` if desired).",
                    "  2. CUSTOM / REFERENCE AUDIO FALLBACK: If Step 2A Custom Audio or Step 1 Reference Audio is attached in the app and the user wants the full uncut track, leave `setAudioBuffer` uncalled (or extract a slice with `extractCustomAudioRange` / `extractReferenceAudioRange` if trimming).",
                    "  3. SYNTHESIZED BEAT FALLBACK: Only if NO Reference Audio, NO Custom Audio, and NO user clip audio are used AND the edit needs beat-synced rhythm (e.g. photo collage / procedural animation), synthesize a beat track via `OfflineAudioContext` and pass it to `runtime.setAudioBuffer(...)`."
                )
            }

            customHeader + (listOf(
                "AUDIO RESOLUTION, UNLIMITED DURATION & ON-THE-FLY TRIMMING (NO 90s LIMIT):",
                "- UNLIMITED AUDIO LENGTH: The engine has NO fixed 90s or 300s cap. Full audio of ANY duration (e.g., 5m, 15m, 1h+) is supported.",
                "- ON-THE-FLY AUDIO TRIMMING APIs (usable inside `async function init(clips)`):",
                "  * User Video Clip audio: `const ab = await runtime.extractAudioRange(clips[idx], startSec, endSec);` (or `await runtime.extractAudio(clips[idx], startSec, endSec)` / `runtime.sliceAudioBuffer(fullBuf, startSec, endSec)`). Each returned AudioBuffer supports `.sampleRate`, `.duration`, `.numberOfChannels`, `.getChannelData(ch)`, and `.slice(s, e)`.",
                "  * Step 1 Reference Video audio: `const ab = await runtime.extractReferenceAudioRange(startSec, endSec);` (or `await runtime.extractReferenceAudio(startSec, endSec)`).",
                "  * Step 2A Custom Attached Music/Audio: `const ab = await runtime.extractCustomAudioRange(startSec, endSec);` (or `await runtime.extractCustomAudio(startSec, endSec)`).",
                "- PRIORITY & PLAYBACK RULES:"
            ) + priorityRules).joinToString("\n")
        }

        val hasTracking = refTracking != null || userClipTracking.isNotEmpty()
        val trackingLines = if (hasTracking) {
            val bundleText = TrackingExportFormatter.formatTrackingBundle(refTracking, userClipTracking)
            listOf(
                "",
                "PRE-VERIFIED ON-DEVICE OBJECT & MOTION TRACKING DATA (ZERO-CLICK TELEMETRY):",
                "- Coordinates `(cx, cy, x, y, w, h)` are normalized `[0..1]` in screen top-left origin (`y=0` top, `y=1` bottom), aligned to each clip's `targetAspect`; `shotId` marks hard scene cuts (`gridCell` shows spatial grid cell e.g. `B2`).",
                "- CRITICAL TRACKING RULES WHEN THIS DATA IS PRESENT:",
                "  1) Embed the verified `shots` and `tracks` keyframe array directly as a constant in your JS code — DO NOT waste startup time scanning dozens of frames with `runtime.detectBoxes(...)` in `init(clips)`!",
                "  2) Interpolate `(cx, cy, x, y, w, h)` ONLY between adjacent keyframes sharing the SAME `shotId` — snap immediately on `shotId` changes so effects/portals never lag behind or smear across cuts!",
                "  3) Pass `{ boxes: [[x, y, w, h]], points: [{ x: cx, y: cy, label: 1 }] }` directly to `runtime.segmentSam(...)` (key SAM cache by `shotId + timeWindow` so masks never leak across cuts).",
                "  4) In GLSL shaders (`v_uv.y = 1` top, `0` bottom), convert screen `cy` using `glY = 1.0 - cy`. On transparent shader outputs (`gl_FragColor = vec4(rgb, a)`), RGB MUST NEVER exceed Alpha (`rgb <= vec3(a)`) to avoid compositor color wrapping glitches!",
                bundleText
            )
        } else {
            emptyList()
        }

        val imageModeBlock = if (outputMode == OutputMode.IMAGE) {
            listOf(
                "",
                "STILL IMAGE MODE DIRECTIVE (TARGET FORMAT: ${imageFormat.label}):",
                "- You are generating a single static edited image rendered at t = 0 (totalDurationSec: 1.0, 1 segment).",
                if (imageFormat == ImageExportFormat.PNG) {
                    "- PNG TRANSPARENCY: The output will be exported as a transparent PNG. If the user prompt requests background removal, cutout, or isolating a subject without adding a replacement backdrop, DO NOT draw an opaque background fillRect (solid black/white) on ctx so the PNG retains genuine transparent alpha."
                } else {
                    "- JPEG COMPOSITING: The output will be exported as JPEG. Paint a clean, complete background layer behind any cutouts so there are no unrendered/black holes."
                },
                "- Focus on high-quality compositing, subject cutouts (via runtime.segmentSam), color grading, and framing. Skip timeline transitions, audio sync, and loops."
            )
        } else {
            emptyList()
        }

        val qrDirectiveLines = if (includeQrInstructions) {
            listOf("", GeminiPrompts.QR_INSTRUCTION_PROMPT_DIRECTIVE)
        } else {
            emptyList()
        }

        val outputFormatBlock = if (includeQrInstructions) {
            listOf(
                "EXACT OUTPUT FORMAT (DO NOT SKIP MARKERS):",
                "Output the three sections below so the app can import your script and instructions directly:",
                "===INSTRUCTION_RESULT===",
                "// 3-5 line setup guide for User 2 (Step 1 reference guide, Step 2A clips needed, audio track, and 1-sentence effect summary)",
                "===JSON_RESULT===",
                "{",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "===CODE_RESULT===",
                "// Pure executable JavaScript defining async function init(clips) and async function renderFrame(ctx, width, height, t, duration, clips)"
            )
        } else {
            listOf(
                "EXACT OUTPUT FORMAT (DO NOT SKIP MARKERS):",
                "Output ONLY the two sections below so the app can import your script directly:",
                "===JSON_RESULT===",
                "{",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "===CODE_RESULT===",
                "// Pure executable JavaScript defining async function init(clips) and async function renderFrame(ctx, width, height, t, duration, clips)"
            )
        }

        val roleHeader = if (outputMode == OutputMode.IMAGE) {
            "You are an expert AI Visual Director, WebGL2/OpenGL ES 3.0 Shader Artist & Real-Time Canvas2D Compositor generating a runnable still image edit script for my Android app (EditoraPRO / QuickJS Engine)."
        } else {
            "You are an expert AI Video Editor, WebGL2/OpenGL ES 3.0 Shader Engineer & Real-Time Canvas2D Director generating a runnable script for my Android app (EditoraPRO / QuickJS Engine)."
        }

        return (listOf(
            roleHeader,
            "",
            "USER PROMPT / EDIT INSTRUCTIONS (HIGHEST PRIORITY):",
            "\"${userPrompt.ifBlank { if (outputMode == OutputMode.IMAGE) "Create a visually polished still image edit from the aligned user media" else "Analyze the reference video A-to-Z (cuts, beats, transitions, effects, grading, cutouts) and recreate it 1:1 using my aligned user media, or create a dynamic rhythm edit if no reference is attached." }}\"",
            "",
            "ALIGNED USER MEDIA ORDER (${clips.size} item(s), clipIndex 0..${max(0, clips.size - 1)} — preserve exact filename & beginning-to-end alignment):",
            clipManifest,
            "JSON clipSummaries: $clipSummariesJson",
            "",
            refBlock,
            "",
            audioBlock
        ) + imageModeBlock + trackingLines + listOf(
            "",
            GeminiPrompts.RUNTIME_DOC_STRING,
            "",
            GeminiPrompts.ENGINE_SELECTION_RULES
        ) + qrDirectiveLines + listOf(
            "",
            "CRITICAL ENGINEERING & QUALITY RULES (NOTHING HARDCODED):",
            "1. MATCH FILE ALIGNMENT BY NAME & INDEX: Map `clips[0]`..`clips[N-1]` strictly according to the ALIGNED USER MEDIA ORDER above (beginning -> middle -> end).",
            "2. NO STRETCHED/SQUASHED PANELS: Always draw images/videos using `runtime.drawCover(ctx, frame, x, y, w, h, zoom)` — NEVER raw stretched `ctx.drawImage(...)`!",
            "3. DYNAMIC SEGMENTATION CHOICE: Decide dynamically between `runtime.segmentMediaPipe` vs `runtime.segmentSam` (pass `{}` for zero-click auto-prompt, or `runtime.detectBoxes` + `runtime.segmentSam` for multi-subject scenes) per the Engine Selection Rules & User Prompt above — never hardcode! For still photos, `runtime.segmentSam(...)` automatically routes through the universal Slot 1 vision engine (or built-in EdgeSAM fallback if empty). Reuse a single consistent `(segW, segH)` per clip so mask caching is 100% instantaneous!",
            "4. SHADERS & COMPOSITING ISOLATION: Use `await runtime.runShader(...)` for FBM procedural skies/smoke, motion blur, bloom, flashes, and grading. PREMULTIPLIED ALPHA GLSL: On transparent shader outputs (`gl_FragColor = vec4(rgb, a)`), RGB MUST NEVER exceed Alpha (`rgb <= vec3(a)`). Always ensure `vec3 outRgb = clamp(rgb, 0.0, 1.0) * a; gl_FragColor = vec4(outRgb, a);` so glow/erosion edges never glitch into teal-green! Always perform `source-in`/`destination-in` tinting on an isolated `runtime.getCanvas(...)`, never directly on main `ctx`.",
            "5. RESOLUTION-INDEPENDENT SCALING & TIMING: Compute every size, coordinate, lineWidth, and font proportionally from `(width, height)`. Parameter `t` is in seconds (`0..duration`); never multiply `t * duration`.${if (outputMode == OutputMode.IMAGE) " In Still Image Mode, set totalDurationSec: 1.0." else ""}",
            "6. APP TECHNICAL VALIDATION COMPLIANCE: The app automatically validates test frames. Your rendered output must contain real visible, non-black, non-uniform content (`nonBlackPct >= 1% && flatPct < 96%`). Always draw background visuals on `ctx` first (unless delivering a transparent PNG cutout)!",
            "7. SELF-CONTAINED SCRIPT: Include any helper functions directly in the script so it runs standalone in QuickJS without external imports.",
            ""
        ) + outputFormatBlock).joinToString("\n")
    }

    fun parseExternalScript(rawText: String, geminiClient: GeminiClient): ParsedExternalScript {
        val trimmed = rawText.trim()
        require(trimmed.isNotBlank()) { "Imported script is empty." }

        val parsed = geminiClient.parseJsonAndCodeResult(trimmed, "renderPipelineCode")
        val plan = geminiClient.decodeJson(parsed.rawJson, Stage2PlanResult())

        val extractedCode = parsed.code.ifBlank {
            extractRawJavaScriptFallback(trimmed)
        }
        require(extractedCode.isNotBlank()) {
            "No runnable JavaScript found. Make sure your script includes async function renderFrame(ctx, width, height, t, duration, clips)."
        }

        return ParsedExternalScript(
            plan = plan,
            code = extractedCode,
            instruction = parsed.instruction
        )
    }

    private fun extractRawJavaScriptFallback(raw: String): String {
        val fenceRegex = Regex("```(?:javascript|js)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val fencedBlocks = fenceRegex.findAll(raw).map { it.groupValues[1].trim() }.toList()
        val bestFence = fencedBlocks.firstOrNull {
            it.contains("renderFrame") || it.contains("renderScene")
        } ?: fencedBlocks.lastOrNull()

        if (!bestFence.isNullOrBlank()) return bestFence

        return if (raw.contains("renderFrame") || raw.contains("renderScene")) {
            raw
        } else {
            ""
        }
    }
}