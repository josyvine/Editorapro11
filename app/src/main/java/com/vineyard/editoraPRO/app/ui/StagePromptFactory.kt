package com.vineyard.editoraPRO.app.ui

import com.vineyard.editoraPRO.app.data.model.ClipAsset
import com.vineyard.editoraPRO.app.data.model.ClipTrackingReport
import com.vineyard.editoraPRO.app.data.model.ImageExportFormat
import com.vineyard.editoraPRO.app.data.model.OutputMode
import com.vineyard.editoraPRO.app.data.model.ReferenceBlueprint
import com.vineyard.editoraPRO.app.data.model.TrackingExportFormatter
import com.vineyard.editoraPRO.app.data.remote.GeminiPrompts
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Exact 1:1 Stage 1 and Stage 2 prompt builders preserving every prompt contract,
 * 5-model selection rule, and RUNTIME_DOC_STRING from the specification.
 * Supports both Video Mode (MP4) and Image Mode (still image in original PNG/JPEG format)
 * with optional QR user instruction bundle generation for script sharing.
 */
object StagePromptFactory {

    private val json = Json { encodeDefaults = false }

    fun buildStage1Prompt(
        isYoutube: Boolean,
        youtubeUrl: String,
        refDurationSec: Float,
        sceneCuts: List<Double>,
        beatsSec: List<Double>
    ): String {
        return listOfNotNull(
            "You are an expert video editing reverse-engineer, compositing analyst & WebGL2/OpenGL ES 3.0 + Canvas2D graphics compiler.",
            if (isYoutube) {
                "Attached: Public YouTube Reference Video ($youtubeUrl). Watch its full video stream AND listen to its audio track carefully to extract exact duration, aspect ratio, every visual cut, beats/pacing, and visual compositing mechanics."
            } else {
                "Attached: (1) The full Reference Video (${"%.2f".format(refDurationSec)}s), (2) An EXACT CUT & BEAT KEYFRAME SHEET showing frames captured right at detected visual cuts and audio beat peaks, and (3) A HELPER 5x5 timestamp index image of that same video (0.0s to ${"%.1f".format(refDurationSec * 0.98f)}s) — strictly an inspection helper, NEVER treat the 5x5 storyboard itself as a grid segment or ending of the video!"
            },
            if (!isYoutube && sceneCuts.isNotEmpty()) {
                "Local MAD scene-cut detector found sharp visual transitions at seconds: $sceneCuts."
            } else null,
            if (!isYoutube && beatsSec.isNotEmpty()) {
                "Local audio pre-scan detected beats at seconds: $beatsSec."
            } else {
                "Listen closely to the audio/music rhythm in the video and report key beat/transition timestamps in meta.beatsSec."
            },
            "",
            GeminiPrompts.RUNTIME_DOC_STRING,
            "",
            GeminiPrompts.ENGINE_SELECTION_RULES,
            "",
            "CRITICAL VISUAL ENGINEERING INSTRUCTIONS (TAKE YOUR TIME — CHRONOLOGICAL 1:1 PRECISION):",
            "1. Do NOT rush or collapse 10-20+ cuts into 4 vague buckets! In your '[LOG] ' lines BEFORE JSON, walk through EVERY SINGLE cut and visual state change chronologically from 0.00s to the end, citing exact timestamps:",
            "   - Exact normalized panel rectangles `[x, y, w, h]` (`0..1`) for any split/collage screens (e.g. 3-panel asymmetric split, stacked 4-panel split, 50/50 vertical split), AND explicitly record whether seams are BORDERLESS (`borderWidth: 0`) or bordered.",
            "   - Exact intro/outro transitions & blur direction (`vertical` motion smear vs `horizontal` vs `radial/zoom` vs slit/curtain wipe, black bar behavior, aspect framing).",
            "   - Exact overlay mechanics: light-trail strand count (e.g. 6-10 flowing curves vs single streak), stroke taper, and blend mode (`lighter`/additive glow), corner sparkles/flares, flashes, beat zoom easing curves, and color grading.",
            "   - Layer stack & cutouts: ONLY report `subjectCutout` if a real foreground cutout overlay ACTUALLY appears in the video (do NOT guess cutouts or 3x3 grids when none exist!). Record `maskEngine: \"mediapipe\" | \"edgesam\"`.",
            "2. Only report grid/split dimensions that ACTUALLY appear in the Reference Video itself (never count the 5x5 or 4-col helper sheets!).",
            "3. Ensure `timelineBlueprint` lists EVERY individual segment/cut chronologically from 0.00s to durationSec with exact `panelRectsNormalized`, `borderless`, `maskOrCutout`, `maskEngine`, and `effectsAndTransitions` details.",
            "",
            "OUTPUT FORMAT (FOLLOW THIS EXACT 3-SECTION ORDER):",
            "Section 1: Stream thorough chronological '[LOG] ' lines documenting EVERY cut/transition from 0.00s to end, exact normalized `[x,y,w,h]` panel layouts, borderless vs bordered, blur direction, light-trail strand count/blend mode, beat zoom easing, flashes, maskEngine selection, and color grading.",
            "Section 2: On a new line output exact marker: ===JSON_RESULT===",
            "Then output ONLY valid JSON (NO code inside this JSON):",
            "{",
            "  \"meta\": {",
            "    \"summary\": \"concise description of the edit style and compositing recipe\",",
            "    \"durationSec\": number,",
            "    \"aspectWidth\": number,",
            "    \"aspectHeight\": number,",
            "    \"gridCols\": number,",
            "    \"gridRows\": number,",
            "    \"persistentOverlay\": \"string\",",
            "    \"beatsSec\": [number],",
            "    \"sceneCutsSec\": [number],",
            "    \"audioMood\": \"string\",",
            "    \"maskEngine\": \"mediapipe | edgesam\"",
            "  },",
            "  \"timelineBlueprint\": [",
            "    {",
            "      \"segmentIndex\": number,",
            "      \"startSec\": number,",
            "      \"endSec\": number,",
            "      \"layout\": \"string\",",
            "      \"panelRectsNormalized\": [[number, number, number, number]],",
            "      \"borderless\": boolean,",
            "      \"requiredClipRole\": \"string\",",
            "      \"effectsAndTransitions\": \"string\",",
            "      \"textOverlays\": [{ \"text\": \"string\", \"startSec\": number, \"endSec\": number, \"style\": \"string\", \"position\": \"string\", \"wordByWord\": boolean }],",
            "      \"maskOrCutout\": \"none | greenScreen | subjectCutout | lumaMask | gridCell | custom\",",
            "      \"maskEngine\": \"mediapipe | edgesam\"",
            "    }",
            "  ]",
            "}",
            "",
            "Section 3: On a new line output exact marker: ===CODE_RESULT===",
            "Then output ONLY raw executable JavaScript defining `const tools = { ... };` with specialized helper functions implementing the EXACT visual effects/compositing mechanics of THIS reference video (using `runtime.runShader(...)` for directional/zoom blurs, bloom, or grading, `runtime.drawCover(...)` for aspect-safe panel framing, `runtime.segmentMediaPipe` / `runtime.detectBoxes` + `runtime.segmentSam` when cutouts are present, additive multi-strand spline helpers if swirling trails exist, etc.). All helper functions in `tools` MUST compute positions, dimensions, line widths, and fonts proportionally from `(width, height)` — NEVER hardcode fixed pixel numbers, keep timing `t` in seconds (never multiply `t * duration`), and any overlay/UI helper function MUST NEVER call `ctx.fillRect(0, 0, w, h)` to wipe the full main canvas! Use ONLY exact `runtime` methods. No external imports."
        ).joinToString("\n")
    }

    fun buildStage2WithRefPrompt(
        extraNotes: String,
        refAnalysis: ReferenceBlueprint,
        sceneCuts: List<Double>,
        beats: List<Double>,
        toolsCode: String,
        clips: List<ClipAsset>,
        customAudioBeats: List<Double>,
        refTracking: ClipTrackingReport? = null,
        userClipTracking: List<ClipTrackingReport> = emptyList(),
        outputMode: OutputMode = OutputMode.VIDEO,
        imageFormat: ImageExportFormat = ImageExportFormat.PNG,
        includeQrInstructions: Boolean = false,
        refHasAudio: Boolean = false,
        customAudioName: String = "",
        customAudioDurationSec: Float = 0f
    ): String {
        val meta = refAnalysis.meta
        val firstAsset = clips.firstOrNull()
        val refAspectStr = "${max(1, meta.aspectWidth)}:${max(1, meta.aspectHeight)}"
        val userAspectStr = firstAsset?.let { "${it.width}x${it.height}" } ?: "none"
        val cutsList = sceneCuts.ifEmpty { meta.sceneCutsSec }
        val beatsList = beats.ifEmpty { meta.beatsSec }
        val clipSummaries = buildClipSummariesJson(clips)
        val trackingLines = buildTrackingPromptSection(refTracking, userClipTracking)

        val audioRule10 = when {
            outputMode == OutputMode.IMAGE ->
                "10. AUDIO (STILL IMAGE MODE): Do NOT extract, synthesize, or set any audio buffer."
            customAudioDurationSec > 0.05f ->
                "10. DYNAMIC AUDIO TIMELINE & TRIMMING (CUSTOM AUDIO ACTIVE): Custom Attached Audio (\"$customAudioName\", ${"%.2f".format(customAudioDurationSec)}s) is available via `runtime.customAudioInfo`. Leave audio APIs UNCALLED to play the full uncut Custom Audio automatically. Whenever the user prompt requests audio changes across clips (trimming custom music, switching to user clip audio, muting specific timelines, ducking music volume to e.g. 0.2 under dialogue, or multi-clip audio sequences), use `await runtime.setAudioTimeline(segments)` where each segment is `{ source: 'custom' | clips[idx] | 'ref', inSec: 0, outSec: -1, atSec: 0, gain: 1.0, fadeInSec: 0, fadeOutSec: 0 }`. Call `runtime.setDuration(totalSec)` to match the final audio length. NEVER extract user clip audio or synthesize oscillator beats over Custom Audio unless the prompt explicitly requests it!"
            refHasAudio ->
                "10. DYNAMIC AUDIO TIMELINE & TRIMMING (REFERENCE VIDEO AUDIO IS PRIMARY DEFAULT): Step 1 Reference Video audio (`runtime.refInfo.audioDuration`) is the PRIMARY DEFAULT SOUNDTRACK for this edit — even when user images OR user video clips (`clips[0..N-1]`, `hasAudio === true`) are uploaded and visually cut, trimmed, slowed, or reordered! Leave audio APIs UNCALLED to play the full uncut Reference Video audio automatically from 0.0s to end. Call `runtime.setDuration(runtime.refInfo.audioDuration)` if you want the video to match the full audio length.\n" +
                "   * MULTI-SOURCE AUDIO SEQUENCING & SWITCHING: Whenever the user prompt asks for audio control across clips (e.g. use Reference Audio on clip 0, stop music and play original clip audio on clip 1 & 2, mute clip 3, trim audio in particular timeline ranges, duck music volume under dialogue, or two-preview workflow->result playback), use `await runtime.setAudioTimeline(segments)`:\n" +
                "     - Each segment in `segments`: `{ source: 'ref' | clips[idx] | 'custom', inSec: start, outSec: end, atSec: timelineStart, gain: 1.0, fadeInSec: 0, fadeOutSec: 0, speed: 1.0 }`.\n" +
                "     - To mute a specific timeline window or clip, leave a gap at that `atSec` or set `gain: 0.0`.\n" +
                "     - To trim Reference Audio to any timeline range `[startSec..endSec]`, pass `{ source: 'ref', inSec: startSec, outSec: endSec, atSec: 0 }`.\n" +
                "     - Call `runtime.setDuration(totalTimelineSec)` to resize the final video to the exact audio length.\n" +
                "   * FORBIDDEN: NEVER call `runtime.extractAudio(...)` or override Reference Audio with user clip audio just because a video clip was visually trimmed in `editPlan`, and NEVER overwrite Reference Audio with `OfflineAudioContext` synth audio unless explicitly instructed by the prompt!"
            else ->
                "10. DYNAMIC AUDIO TIMELINE & ON-THE-FLY TRIMMING (NO LOCAL REF AUDIO): Inside `init(clips)`, use `await runtime.setAudioTimeline(segments)` or `await runtime.extractAudioRange(...)` for dynamic audio sequencing across clips. When trimming a video clip `[inSec, outSec]` with its audio, schedule it in `setAudioTimeline` or pass it to `runtime.setAudioBuffer(ab)`, and call `runtime.setDuration(totalSec)` to size the output cleanly. Synthesize with `OfflineAudioContext` if no clip audio exists and procedural rhythm is required."
        }

        val imageModeHeader = if (outputMode == OutputMode.IMAGE) {
            listOf(
                "",
                "TARGET OUTPUT MODE: STILL EDITED IMAGE (SINGLE FRAME, EXPORTED AS ${imageFormat.label}).",
                "- You are creating a single static edited image rendered at t = 0 (totalDurationSec: 1.0, 1 segment).",
                if (imageFormat == ImageExportFormat.PNG) {
                    "- PNG TRANSPARENCY: The output will be exported as a transparent PNG. If the user prompt requests background removal, cutout, or isolating a subject without adding a replacement backdrop, DO NOT paint an opaque background fillRect (solid black/white) on ctx so the PNG retains its genuine transparent alpha channel."
                } else {
                    "- JPEG COMPOSITING: The output will be exported as JPEG. Paint a clean, complete background layer (solid, gradient, stylized scene, or original background per prompt) behind any cutouts so there are no unrendered black holes."
                },
                "- Focus 100% on high-quality single-image compositing, subject cutouts (via runtime.segmentSam), color grading, and framing. Skip all timeline transitions, audio sync, and temporal loops."
            )
        } else {
            emptyList()
        }

        val qrDirectiveLines = if (includeQrInstructions) {
            listOf("", GeminiPrompts.QR_INSTRUCTION_PROMPT_DIRECTIVE)
        } else {
            emptyList()
        }

        val outputFormatSection = if (includeQrInstructions) {
            listOf(
                "OUTPUT FORMAT (FOLLOW THIS EXACT 4-SECTION ORDER):",
                "Section 1: Stream live '[LOG] ' lines explaining chosen aspectWidth/aspectHeight & duration, any Stage 1 errors overridden, which clipIndex maps to each segment, maskEngine selection, shader/light-wisp strategy, beat snap timing, and audio selection.",
                "Section 2: On a new line output exact marker: ===INSTRUCTION_RESULT===",
                "Then output a concise 3-5 line setup guide for User 2 (e.g. whether reference video is needed in Step 1, recommended clip count & types in Step 2A, audio requirement, and 1-sentence effect summary).",
                "Section 3: On a new line output exact marker: ===JSON_RESULT===",
                "Then output ONLY valid JSON (NO code inside this JSON):",
                "{",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "",
                "Section 4: On a new line output exact marker: ===CODE_RESULT===",
                "Then output ONLY raw executable JavaScript defining `async function init(clips)` and `async function renderFrame(ctx, width, height, t, duration, clips)`."
            )
        } else {
            listOf(
                "OUTPUT FORMAT (FOLLOW THIS EXACT 3-SECTION ORDER):",
                "Section 1: Stream live '[LOG] ' lines explaining chosen aspectWidth/aspectHeight & duration, any Stage 1 errors overridden, which clipIndex maps to each segment, maskEngine selection, shader/light-wisp strategy, beat snap timing, and audio selection.",
                "Section 2: On a new line output exact marker: ===JSON_RESULT===",
                "Then output ONLY valid JSON (NO code inside this JSON):",
                "{",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "",
                "Section 3: On a new line output exact marker: ===CODE_RESULT===",
                "Then output ONLY raw executable JavaScript defining `async function init(clips)` and `async function renderFrame(ctx, width, height, t, duration, clips)`."
            )
        }

        return (listOfNotNull(
            "You are an expert AI Video Editor, WebGL2/OpenGL ES 3.0 Shader Engineer & Real-Time Canvas2D Director.",
            "Generate complete, high-craft JavaScript rendering code combining the Reference Video's exact 1:1 editing mechanics WITH 100% of the User's Prompt instructions and Uploaded Media Assets.",
            "",
            "USER PROMPT / GUIDANCE (HIGHEST PRIORITY — ALWAYS IMPLEMENT EVERY VISUAL REQUEST): \"${extraNotes.ifBlank { "Replicate reference edit style faithfully with user's uploaded media" }}\"",
            "",
            "STAGE 1 REFERENCE BLUEPRINT (DRAFT — verify EVERY cut, layout, border, blur direction, and overlay directly against the attached Reference Video and Cut Sheet, and OVERRIDE Stage 1 wherever Stage 1 missed sub-second cuts or hallucinated grids/cutouts!):",
            json.encodeToString(refAnalysis),
            if (cutsList.isNotEmpty()) "DETECTED VISUAL SCENE CUTS (sec): $cutsList" else null,
            if (beatsList.isNotEmpty()) "DETECTED AUDIO BEATS (sec): $beatsList" else null,
            "",
            "STAGE 1 TOOLS CODE (already passed in as 'tools' parameter — inspect carefully before calling; if Stage 1 tools contain any wrong grid/border/cutout guesses, ignore/override them and implement cleanly! Do NOT redeclare `const tools = ...`, and NEVER call a `tools` helper AFTER drawing media if that helper calls `ctx.fillRect(0, 0, w, h)`!):",
            toolsCode.ifBlank { "/* empty */" },
            "",
            "UPLOADED USER MEDIA ITEMS (${clips.size} items, clipIndex 0..${max(0, clips.size - 1)}):",
            clipSummaries,
            "REFERENCE ASPECT RATIO: $refAspectStr | PRIMARY USER MEDIA NATIVE SIZE: $userAspectStr",
            if (outputMode == OutputMode.VIDEO && refHasAudio) {
                "REFERENCE VIDEO AUDIO (PRIMARY DEFAULT TRACK): Available via `runtime.refInfo.audioDuration` and `runtime.refInfo.beats`. Supplied automatically by the app if audio APIs are NOT called. Only trim via `await runtime.extractReferenceAudioRange(startSec, endSec)` or schedule via `await runtime.setAudioTimeline([...])` if the user explicitly asks to trim reference audio or mix multiple audio sources."
            } else null,
            if (outputMode == OutputMode.VIDEO && customAudioDurationSec > 0.05f) {
                "CUSTOM ATTACHED AUDIO (PRIMARY TRACK WHEN ATTACHED): \"$customAudioName\" (${"%.2f".format(customAudioDurationSec)}s) via `runtime.customAudioInfo` | Beats(sec): $customAudioBeats | Supplied automatically if audio APIs are NOT called. Trim or schedule via `await runtime.setAudioTimeline([...])` or `await runtime.extractCustomAudioRange(...)` if user requests trimming."
            } else if (outputMode == OutputMode.VIDEO && customAudioBeats.isNotEmpty()) {
                "CUSTOM ATTACHED AUDIO BEATS (sec): $customAudioBeats"
            } else null
        ) + imageModeHeader + trackingLines + listOf(
            "",
            GeminiPrompts.RUNTIME_DOC_STRING,
            "",
            GeminiPrompts.ENGINE_SELECTION_RULES
        ) + qrDirectiveLines + listOf(
            "",
            "CRITICAL VISUAL & 1:1 CRAFT RULES:",
            "1. PROMPT & REAL-VIDEO OVERRIDE RULE: Verify the attached Reference Video directly and follow its real cuts/effects 1:1, EXCEPT anywhere the User Prompt adds, modifies, or overrides visuals (e.g. 'keep his premises as original', 'original aspect ratio', 'no 3x3 grid', 'no white borders', 'add an animated piano', 'resize photos to fit tile grid', 'remove unwanted clips'). You MUST draw/animate ALL user-requested visual elements on the canvas in `renderFrame()` — NEVER omit them and NEVER replace a visual request with audio-only SFX!",
            "2. NO STRETCHED/SQUASHED PANELS (MANDATORY): NEVER use raw stretched `ctx.drawImage(frame, 0, 0, frame.width, frame.height, x, y, w, h)` on split/collage panels! ALWAYS draw EVERY panel and fullscreen image/video using `runtime.drawCover(ctx, frame, x, y, w, h, zoom)` so faces and subjects are NEVER squashed!",
            "3. REAL SHADERS FOR MOTION BLUR, SLIT SMEARS, BLOOM & GRADING: Use `runtime.runShader(key, width, height, fragmentGlsl, { u_tex: srcCanvas }, { ... })` for directional/vertical/zoom motion blur, slit reveal smears, highlights/bloom, and cinematic color grading! PREMULTIPLIED ALPHA GLSL: On transparent shader outputs (`gl_FragColor = vec4(rgb, a)`), RGB MUST NEVER exceed Alpha (`rgb <= vec3(a)`). Always ensure `vec3 outRgb = clamp(rgb, 0.0, 1.0) * a; gl_FragColor = vec4(outRgb, a);` so glow/erosion edges never glitch into teal-green!",
            "4. MULTI-STRAND LIGHT WISPS (6-10 ADDITIVE SPLINES): When creating glowing swirling white light-streak ribbons/wisps, draw 6-10 organic curving spline strands with `ctx.globalCompositeOperation = 'lighter'`, tapering widths/alphas, and soft white glow!",
            "5. BEAT-SYNCED CUTS & EXPONENTIAL EASE-OUT ZOOM SNAPS: Sync scene cuts and zoom pulses directly to `runtime.refInfo.beats` / `runtime.customAudioInfo.beats` / `sceneCuts` using crisp exponential ease-out snaps (`1 + amp * Math.exp(-decay * dtSinceBeat)`)!",
            "6. DYNAMIC ASPECT RATIO & DURATION: Output `aspectWidth`, `aspectHeight`, and `totalDurationSec` in JSON dynamically! In addition, inside `init(clips)` scripts CAN call `runtime.setDuration(totalSec)` on the fly to match the exact Reference Audio duration (`runtime.refInfo.audioDuration`), Custom Audio duration, or the sum of kept clip segments so no audio is cut off! If the prompt asks to keep the user video's original premises/aspect ratio/duration, set `aspectWidth` & `aspectHeight` to primary user clip's native dimensions (${firstAsset?.let { "${it.width}, ${it.height}" } ?: "9, 16"}) and duration to its duration (or slow/stretch video `(t / duration) * clip.duration` to fill the entire audio track).${if (outputMode == OutputMode.IMAGE) " For Still Image Mode, set totalDurationSec: 1.0." else ""}",
            "7. 'clips' passed to init(clips) and renderFrame(ctx, width, height, t, duration, clips) contains clip metadata & media descriptors. Always fetch frames via `const frame = await runtime.getFrame(clip, localTime)` before drawing or segmenting.",
            "8. COMPOSITING ISOLATION & PUTIMAGEDATA RULE (CRITICAL): If applying `globalCompositeOperation = 'source-in'` or `'destination-in'` to tint a cutout solid white or colored, ALWAYS do it on an isolated offscreen canvas (`runtime.getCanvas('tintTemp', width, height)`) and draw that offscreen canvas onto `ctx` — NEVER call `source-in` + `fillRect` directly on main `ctx` after drawing a background! NEVER use `putImageData()` together with `globalCompositeOperation = 'destination-in'` (Canvas2D `putImageData` ignores compositing modes and overwrites pixels); instead use `await runtime.segmentSam(...)` or `await runtime.segmentMediaPipe(...)` directly, as both return a ready-to-draw transparent RGBA cutout canvas!",
            "9. CUTOUTS, BACKGROUND REMOVAL & CUSTOM SLOT ROUTING (CRITICAL):",
            "   - USER ENGINE OVERRIDE: If the user prompt specifies an engine (`EdgeSAM`, `SAM`, `Slot 1`, `Slot 2`, `MediaPipe`), ALWAYS use that exact engine (`runtime.segmentSam` for EdgeSAM/SAM/Slot 1/Slot 2; `runtime.segmentMediaPipe` for MediaPipe).",
            "   - DEFAULT CUTOUT ROUTING: For background removal (`remove background`, `keep only my body`, `isolate subject`, `cutout`), prefer `const cutout = await runtime.segmentSam(frame, Math.min(width, 720), Math.min(height, 720), {}, 0.14);` — it automatically routes through Custom Slot 2 (Video Tracking) if loaded, Custom Slot 1 (Universal Cutout) for photos & video fallback, or Built-in EdgeSAM when slots are empty! Only use `runtime.segmentMediaPipe` when explicitly requested by the user or for fast multi-person crowd tracking.",
            "   - BACKGROUND REMOVAL VS. KEEP ORIGINAL BODY: When the user asks to remove the background (`remove background`, `keep only my body`, `keep my body original`), NEVER draw the original unmasked video `frame` onto `ctx` as the background (`runtime.drawCover(ctx, frame, ...)` on main `ctx`)! First paint a clean backdrop (solid `#000000`, dark studio gradient `#141923` to `#0b0e14`, or stylized scene), then draw `cutout` directly using `runtime.drawCover(ctx, cutout, 0, 0, width, height, 1.0)` so the subject's original RGB face, skin, and clothes stay 100% intact (NOT a black/dark silhouette!). Only keep the original video background if the user explicitly asks to keep their background/premises intact.",
            "   - Reuse a single consistent `(segW, segH)` per clip (e.g. `Math.min(width, 720)`) so mask caching is fast across frames. Use `runtime.chromaKey(...)` for green-screen removal.",
            audioRule10,
            "11. EXACT TILE PLATE & GRID SIZING: If one of the user's images is a background/tile grid plate, draw THAT exact tile image as the background, count its EXACT columns and rows, and fill 100% of each tile interior cleanly using `runtime.drawCover(...)`.",
            "12. Do NOT declare `const tools = ...` in your code (Stage 1 `tools` is already in scope). Declare variables cleanly inside each `if/else` branch.",
            "13. TEXT SIZING & SAFETY: Use proportional font size (`Math.round(width * 0.068)`) and pass `width * 0.88` as `maxWidth` in `ctx.fillText(text, x, y, width * 0.88)`.",
            "14. RESOLUTION-INDEPENDENT SCALING & TIMING: NEVER hardcode fixed pixel coordinates — compute EVERY position, dimension, lineWidth, radius, and fontSize proportionally from `(width, height)`. Name the 4th parameter `t` (in seconds from `0` to `duration`), never multiply `t * duration`, and draw directly onto `ctx`.",
            ""
        ) + outputFormatSection).joinToString("\n")
    }

    fun buildStage2NoRefPrompt(
        extraNotes: String,
        clips: List<ClipAsset>,
        customAudioName: String,
        customAudioDurationSec: Float,
        customAudioBeats: List<Double>,
        userClipTracking: List<ClipTrackingReport> = emptyList(),
        outputMode: OutputMode = OutputMode.VIDEO,
        imageFormat: ImageExportFormat = ImageExportFormat.PNG,
        includeQrInstructions: Boolean = false
    ): String {
        val defaultDur = when {
            outputMode == OutputMode.IMAGE -> 1
            customAudioDurationSec > 0.2f -> customAudioDurationSec.roundToInt().coerceIn(5, 30)
            clips.any { !it.isImage } -> clips.first { !it.isImage }.durationSec.roundToInt().coerceIn(6, 20)
            else -> 10
        }
        val firstAsset = clips.firstOrNull()
        val clipSummaries = buildClipSummariesJson(clips)
        val trackingLines = buildTrackingPromptSection(null, userClipTracking)

        val imageModeHeader = if (outputMode == OutputMode.IMAGE) {
            listOf(
                "",
                "TARGET OUTPUT MODE: STILL EDITED IMAGE (SINGLE FRAME, EXPORTED AS ${imageFormat.label}).",
                "- You are creating a single static edited image rendered at t = 0 (totalDurationSec: 1.0, 1 segment).",
                if (imageFormat == ImageExportFormat.PNG) {
                    "- PNG TRANSPARENCY: The output will be exported as a transparent PNG. If the user prompt requests background removal, cutout, or isolating a subject without adding a replacement backdrop, DO NOT paint an opaque background fillRect (solid black/white) on ctx so the PNG retains its genuine transparent alpha channel."
                } else {
                    "- JPEG COMPOSITING: The output will be exported as JPEG. Paint a clean, complete background layer (solid, gradient, stylized scene, or original background per prompt) behind any cutouts so there are no unrendered black holes."
                },
                "- Focus 100% on high-quality single-image compositing, subject cutouts (via runtime.segmentSam), color grading, and framing. Skip all timeline transitions, audio sync, and temporal loops."
            )
        } else {
            emptyList()
        }

        val qrDirectiveLines = if (includeQrInstructions) {
            listOf("", GeminiPrompts.QR_INSTRUCTION_PROMPT_DIRECTIVE)
        } else {
            emptyList()
        }

        val outputFormatSection = if (includeQrInstructions) {
            listOf(
                "OUTPUT FORMAT (FOLLOW THIS EXACT 4-SECTION ORDER):",
                "Section 1: Stream live '[LOG] ' lines describing your visual plan, asset roles, maskEngine selection, audio source, scene layers, and timing.",
                "Section 2: On a new line output exact marker: ===INSTRUCTION_RESULT===",
                "Then output a concise 3-5 line setup guide for User 2 (e.g. whether reference video is needed in Step 1, recommended clip count & types in Step 2A, audio requirement, and 1-sentence effect summary).",
                "Section 3: On a new line output exact marker: ===JSON_RESULT===",
                "Then output ONLY valid JSON (NO code inside this JSON):",
                "{",
                "  \"summary\": \"concise description of generated video\",",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "",
                "Section 4: On a new line output exact marker: ===CODE_RESULT===",
                "Then output ONLY raw executable JavaScript defining `async function init(clips)` and `async function renderFrame(ctx, width, height, t, duration, clips)`."
            )
        } else {
            listOf(
                "OUTPUT FORMAT (FOLLOW THIS EXACT 3-SECTION ORDER):",
                "Section 1: Stream live '[LOG] ' lines describing your visual plan, asset roles, maskEngine selection, audio source, scene layers, and timing.",
                "Section 2: On a new line output exact marker: ===JSON_RESULT===",
                "Then output ONLY valid JSON (NO code inside this JSON):",
                "{",
                "  \"summary\": \"concise description of generated video\",",
                "  \"aspectWidth\": number,",
                "  \"aspectHeight\": number,",
                "  \"totalDurationSec\": number,",
                "  \"editPlan\": [ { \"segmentIndex\": number, \"clipIndex\": number, \"inSec\": number, \"outSec\": number, \"role\": \"string\" } ]",
                "}",
                "",
                "Section 3: On a new line output exact marker: ===CODE_RESULT===",
                "Then output ONLY raw executable JavaScript defining `async function init(clips)` and `async function renderFrame(ctx, width, height, t, duration, clips)`."
            )
        }

        return (listOfNotNull(
            if (outputMode == OutputMode.IMAGE) {
                "You are an elite AI Image Director, WebGL2/OpenGL ES 3.0 Shader Artist & Procedural Canvas2D Compositor."
            } else {
                "You are an elite AI Video Director, WebGL2/OpenGL ES 3.0 Shader Engineer & Procedural Canvas2D Animator."
            },
            if (outputMode == OutputMode.IMAGE) {
                "There is NO reference video — you are creating a high-quality still edited image from scratch based strictly on the User's Prompt and Uploaded Media Assets."
            } else {
                "There is NO reference video — you are creating the entire video edit and/or procedural animation from scratch based strictly on the User's Prompt and any Uploaded Media Assets."
            },
            "",
            "USER PROMPT: \"${extraNotes.ifBlank { if (outputMode == OutputMode.IMAGE) "Create a dynamic, visually polished image edit from the uploaded assets" else "Create a dynamic, visually polished rhythm edit from the uploaded assets" }}\"",
            "UPLOADED USER MEDIA ITEMS (${clips.size} items, clipIndex 0..${max(0, clips.size - 1)}):",
            clipSummaries,
            if (outputMode == OutputMode.VIDEO) {
                if (customAudioDurationSec > 0.05f) {
                    "ATTACHED CUSTOM AUDIO (PRIMARY SOUNDTRACK): \"$customAudioName\" (${"%.2f".format(customAudioDurationSec)}s) via `runtime.customAudioInfo`. Detected beat peaks (sec): $customAudioBeats\n" +
                        "AUDIO HIERARCHY & ON-THE-FLY TRIMMING (CUSTOM AUDIO ACTIVE): The app automatically supplies \"$customAudioName\" as the soundtrack. Leave audio APIs UNCALLED when using the full uncut Custom Audio track. Use `await runtime.setAudioTimeline([...])` if the user asks to trim custom audio, duck music under dialogue, mute particular timeline windows, or switch to individual clip audio. Call `runtime.setDuration(totalSec)` to match the final audio length. NEVER extract user clip audio or synthesize `OfflineAudioContext` audio over Custom Audio unless explicitly requested!"
                } else {
                    "DYNAMIC AUDIO TIMELINE & ON-THE-FLY TRIMMING (NO 90s LIMIT): Any audio duration (5m, 15m, 1h+) is supported across all uploaded clips. " +
                        "Inside `init(clips)`, scripts CAN sequence and mix audio from ANY uploaded clip on the fly using `await runtime.setAudioTimeline(segments)`:\n" +
                        "  * Each segment in `segments`: `{ source: clips[idx] | 'custom' | audioBuffer, inSec: 0, outSec: -1, atSec: 0, gain: 1.0, fadeInSec: 0, fadeOutSec: 0, speed: 1.0 }`.\n" +
                        "  * Use this for: multi-source audio switching, trimming specific clip audio ranges, ducking audio, or muting particular timelines (`gain: 0` or gap).\n" +
                        "  * Call `runtime.setDuration(totalSec)` on the fly so the video timeline perfectly matches your audio and kept video segments! Synthesize with `OfflineAudioContext` if no clip audio exists and sound is implied."
                }
            } else null
        ) + imageModeHeader + trackingLines + listOf(
            "",
            GeminiPrompts.RUNTIME_DOC_STRING,
            "",
            GeminiPrompts.ENGINE_SELECTION_RULES
        ) + qrDirectiveLines + listOf(
            "",
            "CAPABILITIES & QUALITY RULES (NOTHING HARDCODED — BUILD EVERYTHING DYNAMICALLY):",
            "1. ASPECT RATIO & DURATION: Choose `aspectWidth`, `aspectHeight`, and `totalDurationSec` in JSON based on the user's prompt & assets (e.g., if user uploaded a clip like ${firstAsset?.let { "${it.width}x${it.height}" } ?: "9:16"}, match its aspect ratio; if user asks for a cinematic anime landscape scene, use 16:9; for reels/shorts use 9:16; suggested duration ~${defaultDur}s unless prompt specifies otherwise). Inside `init(clips)`, scripts CAN call `runtime.setDuration(totalSec)` on the fly to match the exact Custom Audio duration (`runtime.customAudioInfo.duration`) or the sum of kept clip segments.${if (outputMode == OutputMode.IMAGE) " In Still Image Mode, set totalDurationSec: 1.0." else ""}",
            "2. FULL-FRAME VIDEO PREVIEW NOTE: Every video contact sheet attached shows 4 labeled timestamps of ONE full-screen video (NOT a 4-quadrant split video unless raw frames themselves contain visible split borders).",
            "3. NO STRETCHED PANELS: Always draw images/videos inside panels with `runtime.drawCover(ctx, frame, x, y, w, h, zoom)` — NEVER raw stretched `ctx.drawImage(...)`!",
            "4. SHADERS & MULTI-STRAND EFFECTS: Use `runtime.runShader(...)` for blurs, bloom, glows, and color grading; use 6-10 layered additive (`lighter`) curves for light trails/wisps. PREMULTIPLIED ALPHA GLSL: On transparent shader outputs (`gl_FragColor = vec4(rgb, a)`), RGB MUST NEVER exceed Alpha (`rgb <= vec3(a)`). Always ensure `vec3 outRgb = clamp(rgb, 0.0, 1.0) * a; gl_FragColor = vec4(outRgb, a);` so glow/erosion edges never glitch into teal-green!",
            "5. COMPOSITING ISOLATION & PUTIMAGEDATA RULE (CRITICAL): If applying `globalCompositeOperation = 'source-in'` or `'destination-in'`, ALWAYS do it on an isolated offscreen canvas (`runtime.getCanvas(...)`), NEVER directly on main `ctx` after drawing a background! NEVER use `putImageData()` with `globalCompositeOperation = 'destination-in'` (Canvas2D `putImageData` ignores compositing modes and overwrites pixels); instead call `await runtime.segmentSam(...)` or `await runtime.segmentMediaPipe(...)` which already return a clean transparent RGBA cutout canvas!",
            "6. CUTOUTS, BACKGROUND REMOVAL & CUSTOM SLOT ROUTING (CRITICAL):",
            "   - USER ENGINE OVERRIDE: If the user prompt specifies an engine (`EdgeSAM`, `SAM`, `Slot 1`, `Slot 2`, `MediaPipe`), ALWAYS use that exact engine (`runtime.segmentSam` for EdgeSAM/SAM/Slot 1/Slot 2; `runtime.segmentMediaPipe` for MediaPipe).",
            "   - DEFAULT CUTOUT ROUTING: For background removal (`remove background`, `keep only my body`, `isolate subject`, `cutout`), prefer `const cutout = await runtime.segmentSam(frame, Math.min(width, 720), Math.min(height, 720), {}, 0.14);` — it automatically routes through Custom Slot 2 (Video Tracking) if loaded, Custom Slot 1 (Universal Cutout) for photos & video fallback, or Built-in EdgeSAM when slots are empty! Only use `runtime.segmentMediaPipe` when explicitly requested by the user or for fast multi-person crowd tracking.",
            "   - BACKGROUND REMOVAL VS. KEEP ORIGINAL BODY: When the user asks to remove the background (`remove background`, `keep only my body`, `keep my body original`), NEVER draw the original unmasked video `frame` onto `ctx` as the background (`runtime.drawCover(ctx, frame, ...)` on `ctx`)! Paint a clean backdrop (solid `#000000`, dark studio gradient `#141923` to `#0b0e14`, or stylized scene) FIRST, then draw `cutout` directly with `runtime.drawCover(ctx, cutout, 0, 0, width, height, 1.0)` so the subject's original RGB face, skin, and clothes stay 100% intact (NOT a black/dark silhouette!).",
            "   - Reuse a single consistent `(segW, segH)` per clip so mask caching is fast across frames. Use `runtime.chromaKey(...)` for green-screen removal.",
            "7. PURE PROMPT / PROCEDURAL ANIMATION: Even with 0 uploaded clips, paint rich, multi-layered Canvas2D/OpenGL shader art in `renderFrame(ctx, width, height, t, duration, clips)`.",
            "8. Always keep code deterministic for time `t` (never rely on `Date.now()` or unseeded `Math.random()` inside `renderFrame`).",
            "9. TEXT SAFETY: Scale font sizes proportionally (`Math.round(width * 0.06)`) and pass `maxWidth` to `ctx.fillText`.",
            "10. RESOLUTION-INDEPENDENT SCALING & TIMING: NEVER hardcode fixed pixel coordinates — compute EVERY position, dimension, lineWidth, radius, and fontSize proportionally from `(width, height)`. Name the 4th parameter `t` (in seconds from 0 to `duration`) and never multiply `t * duration`.",
            ""
        ) + outputFormatSection).joinToString("\n")
    }

    private fun buildTrackingPromptSection(
        refTracking: ClipTrackingReport?,
        userClipTracking: List<ClipTrackingReport>
    ): List<String> {
        if (refTracking == null && userClipTracking.isEmpty()) return emptyList()
        val bundleText = TrackingExportFormatter.formatTrackingBundle(refTracking, userClipTracking)
        return listOf(
            "",
            "PRE-VERIFIED ON-DEVICE OBJECT & MOTION TRACKING DATA (ZERO-CLICK TELEMETRY):",
            "- Coordinates `(cx, cy, x, y, w, h)` are normalized `[0..1]` in screen top-left origin (`y=0` top, `y=1` bottom), aligned to target canvas cover-crop; `shotId` marks hard scene cuts (`gridCell` shows spatial grid cell e.g. `B2`).",
            "- CRITICAL TRACKING RULES WHEN THIS DATA IS PRESENT:",
            "  1) Embed the verified `shots` and `tracks` keyframe array directly as a constant in your JS code — DO NOT waste startup time scanning frames with `runtime.detectBoxes(...)` in `init(clips)`!",
            "  2) Interpolate `(cx, cy, x, y, w, h)` ONLY between adjacent keyframes sharing the SAME `shotId` — snap immediately on `shotId` changes so effects/portals never lag behind or smear across cuts!",
            "  3) Pass `{ boxes: [[x, y, w, h]], points: [{ x: cx, y: cy, label: 1 }] }` directly to `runtime.segmentSam(...)` (key SAM cache by `shotId + timeWindow` so masks never leak across cuts).",
            "  4) In GLSL shaders (`v_uv.y = 1` top, `0` bottom), convert screen `cy` using `glY = 1.0 - cy`.",
            bundleText
        )
    }

    fun buildClipSummariesJson(clips: List<ClipAsset>): String {
        return clips.mapIndexed { idx, c ->
            """{"clipIndex":$idx,"type":"${if (c.isImage) "image" else "video"}","name":${json.encodeToString(c.name)},"durationSec":${"%.2f".format(c.durationSec)},"width":${c.width},"height":${c.height},"hasAudio":${c.hasAudio},"audioDurationSec":${"%.2f".format(c.effectiveAudioDurationSec)}}"""
        }.joinToString(",", "[", "]")
    }
}