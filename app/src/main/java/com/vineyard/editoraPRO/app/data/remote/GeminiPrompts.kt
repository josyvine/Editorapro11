package com.vineyard.editoraPRO.app.data.remote

/**
 * Exact prompt engineering contracts, RUNTIME_DOC_STRING, 5-model Engine Selection Rules,
 * and QR Code User Setup Instruction Contracts uniting Instruction Set 1, Instruction Set 3,
 * and the reference web architecture.
 */
object GeminiPrompts {

    const val DELIMITER_INSTRUCTION: String = "===INSTRUCTION_RESULT==="
    const val DELIMITER_JSON: String = "===JSON_RESULT==="
    const val DELIMITER_CODE: String = "===CODE_RESULT==="

    val RUNTIME_DOC_STRING: String = listOf(
        "EXACT HOST RUNTIME API (passed as 'runtime' — raw primitives & GPU shader execution, ONLY use these exact methods):",
        "- clips metadata in init(clips) & renderFrame(..., clips): array of { clipIndex, isImage, name, duration, durationSec, width, height, hasAudio, audioDuration }.",
        "- runtime.refInfo (read-only Step 1 Reference Video telemetry in init & renderFrame): { loaded, hasAudio, duration, audioDuration, width, height, beats, sceneCuts }. ALWAYS inspect `runtime.refInfo` dynamically instead of hardcoding reference lengths or beat timestamps!",
        "- runtime.customAudioInfo (read-only Step 2A Custom Attached Audio telemetry): { loaded, name, duration, beats }. ALWAYS inspect `runtime.customAudioInfo` dynamically when custom audio is attached!",
        "- runtime.setDuration(seconds) -> dynamically sets/overrides the final video timeline duration inside `init(clips)` on the fly! Use this so scripts adapt automatically to any Reference Audio (`runtime.refInfo.audioDuration`), Custom Audio (`runtime.customAudioInfo.duration`), slowed clip, or trimmed multi-clip sum instead of locking to static JSON numbers.",
        "- runtime.getCanvas(key, w, h) -> returns reusable offscreen canvas of size w x h (ALWAYS perform masking/tinting/`source-in` compositing on an isolated offscreen canvas — NEVER run `source-in`/`destination-in` directly on main `ctx` after drawing background!).",
        "- await runtime.getFrame(mediaEl, timeSec) -> works for BOTH videos AND images! ALWAYS use `getFrame` to fetch readable frame snapshots before drawing or segmenting. (`await runtime.seekClip(mediaEl, timeSec)` seeks video as well, though `getFrame` is preferred.)",
        "- runtime.drawCover(ctx, media, x, y, w, h, zoom=1) -> draws media covering rect (x,y,w,h) without stretching/squashing aspect ratio (prefer `runtime.drawCover` or 5-arg `ctx.drawImage(surf, dx, dy, dw, dh)` over 9-arg crop `drawImage`).",
        "- await runtime.runShader(key, outW, outH, fragmentGlsl, texturesMap={}, uniformsMap={}) -> async raw WebGL2/OpenGL ES 3.0 GPU fragment shader runner! Always `await` it. Supports GLSL ES 1.00 and `#version 300 es`, auto-provides `v_uv` (0..1) and `u_resolution` (vec2(outW, outH)), binds textures and uniforms, returns canvas ready for `ctx.drawImage()`.",
        "  * GLSL ORIENTATION & TYPES (CRITICAL): Inside fragmentGlsl, `v_uv.y = 1.0` is TOP and `v_uv.y = 0.0` is BOTTOM (opposite of Canvas2D & `detectBoxes`, where `y = 0` is TOP; convert screen Y via `glY = 1.0 - screenY`). In `#version 300 es`, explicitly declare `precision highp float;`, `in vec2 v_uv;`, `out vec4 fragColor;`, `uniform vec2 u_resolution;` (if used), and matching `uniform sampler2D` for every key in `texturesMap`. `uniformsMap` supports `number`, `boolean`, `number[2..4]` (vec2-4), `number[4|9|16]` (mat2-4), and flat `number[]` arrays.",
        "  * PREMULTIPLIED ALPHA GLSL RULE (CRITICAL): On transparent shader outputs (`gl_FragColor = vec4(rgb, a)`), RGB MUST NEVER exceed Alpha (`rgb <= vec3(a)`). If RGB > A on mobile GPU/Skia compositing, channels wrap and turn bright red glow or sand erosion holes into TEAL-GREEN glitches! Always ensure `outRgb = clamp(rgb, 0.0, 1.0) * a; gl_FragColor = vec4(outRgb, a);`.",
        "- await runtime.detectBoxes(mediaEl, timeSec=0) -> returns [{ label: string, score: number, box: [x,y,w,h] }] (0..1 normalized) for 80 object classes. Always read coordinates from `b.box[0..3]` (x, y, w, h), NOT `b.x`/`b.width`.",
        "- await runtime.getMediaPipeMask(mediaEl, w, h) -> returns raw { width, height, data: Float32Array } (0.0..1.0) of ALL humans (front, back, side & crowds). NOTE: NEVER pass raw mask ImageData to `putImageData` with `destination-in` — `putImageData` ignores `globalCompositeOperation`; use `segmentSam` or `segmentMediaPipe` directly for cutouts.",
        "- await runtime.segmentMediaPipe(mediaEl, w, h, featherOrOpts=0.45) -> transparent RGBA cutout canvas of ALL humans.",
        "- await runtime.getSamMask(mediaEl, w, h, promptOpts={}) -> promptOpts = { boxes: [[x,y,w,h], ...], points: [{x,y,label:1|0}, ...] } (omit or pass {} for native zero-click auto-detection + auto-center click on the dominant foreground subject; do NOT hardcode arbitrary points). Returns { width, height, data: Float32Array } (0.0..1.0).",
        "- await runtime.segmentSam(mediaEl, w, h, promptOpts={}, featherOrOpts=0.45) -> transparent HD RGBA cutout canvas of prompted or auto-detected subject! Automatically routes through Custom Slot 2 (Video Tracking) for videos if loaded, Custom Slot 1 (Universal Cutout) for still photos and video fallback, or Built-in EdgeSAM when both slots are empty. Always reuse a single consistent (w, h) per clip (e.g. `Math.min(width, 720)`) so native MaskCacheManager caching is instantaneous!",
        "- runtime.chromaKey(mediaEl, w, h, targetRGB=[0,200,0], tolerance=90, feather=35) -> chroma-key cutout canvas.",
        "- await runtime.setAudioTimeline(segments) -> NATIVE MULTI-SOURCE AUDIO SEQUENCER & MIXER (prefer this for all multi-clip switching, trimming, muting, or ducking!). Each entry in `segments`: `{ source: 'ref' | 'custom' | clips[idx] | audioBuffer, inSec: 0, outSec: -1, atSec: 0, gain: 1.0, fadeInSec: 0, fadeOutSec: 0, speed: 1.0 }`. Supports unlimited durations, placing Reference/Custom audio on any clip or timeline position (`atSec`), stopping/switching to individual clip original audio, overlapping ducking (`gain: 0.2` under voice), muting timeline windows (leave a gap or set `gain: 0`), or muting everything (`await runtime.setAudioTimeline([])`).",
        "- Range & single-buffer audio APIs: `await runtime.extractAudioRange(clip, startSec, endSec)` (or synchronous `runtime.extractAudio(clip)` when no range args passed), `await runtime.extractReferenceAudioRange(startSec, endSec)`, `await runtime.extractCustomAudioRange(startSec, endSec)`, `runtime.sliceAudioBuffer(buf, startSec, endSec)`, and `runtime.setAudioBuffer(audioBuffer)`. Leave BOTH `setAudioTimeline` and `setAudioBuffer` uncalled when keeping the full uncut Reference Audio or Custom Audio as-is.",
        "- SHIMMED WEB AUDIO (`OfflineAudioContext` ONLY): `new OfflineAudioContext(channels, length, sampleRate)` (supports mono & stereo) with `createOscillator()` (sine/triangle/square/sawtooth), `createGain()`, `createBiquadFilter()`, `createBuffer()`, `createBufferSource()`, `AudioParam` ramps (`setValueAtTime`, `linearRampToValueAtTime`, `exponentialRampToValueAtTime`), and `await oac.startRendering()`. `new Audio()` and `decodeAudioData()` are NOT supported.",
        "- QUICKJS SANDBOX & CANVAS2D BOUNDARIES (CRITICAL — NOT A BROWSER): `window`, `document`, `OffscreenCanvas`, `new Image()`, `fetch()`, `requestAnimationFrame()`, `Path2D`, `createConicGradient()`, and `ctx.filter` (`blur(...)`, `brightness(...)`) DO NOT EXIST! Use `runtime.getCanvas(...)` for offscreen surfaces and `await runtime.runShader(...)` for blurs/bloom/color grading. Also `putImageData()` ignores `globalCompositeOperation`, so NEVER use `putImageData()` for `destination-in` masking. Supported Canvas2D APIs: `save/restore`, `translate/rotate/scale/transform/setTransform/resetTransform`, `fillRect/strokeRect/clearRect`, `beginPath/closePath/moveTo/lineTo/quadraticCurveTo/bezierCurveTo/rect/roundRect/arc/ellipse/fill/stroke/clip`, `createLinearGradient/createRadialGradient/addColorStop`, `lineWidth/lineCap/lineJoin/miterLimit/setLineDash/lineDashOffset`, `globalAlpha`, `globalCompositeOperation`, `shadowColor/shadowBlur/shadowOffsetX/Y`, `font/textAlign/textBaseline/measureText/fillText/strokeText`, `getImageData/putImageData`.",
        "- MOBILE PERFORMANCE & CACHE RULES: Keep `detectBoxes` scans in `init()` <= 44 frames. For multi-image collages, cache pre-cropped thumbnails into compact `runtime.getCanvas(...)` surfaces (<= 400x400) rather than re-decoding >18 full-res frames per tick. Always reuse consistent `(segW, segH)` per clip in `segmentSam` / `segmentMediaPipe` so native `MaskCacheManager` caches masks cleanly.",
        "- STATE & CANVAS CONTRACT: Draw directly onto passed 'ctx' (do NOT 'return canvas;'). Store persistent state in top-level variables. Compute all sizes and coordinates proportionally from (width, height). Time 't' is in seconds (0..duration); never multiply 't * duration'."
    ).joinToString("\n")

    val ENGINE_SELECTION_RULES: String = listOf(
        "SEGMENTATION ENGINE SELECTION RULES (ZERO-CLICK AUTO-SELECTION ACROSS ALL MODES):",
        "0. HONOR EXPLICIT USER PROMPT OVERRIDE FIRST:",
        "   - If the user prompt specifies an engine or slot (`use EdgeSAM`, `use SAM`, `use Slot 1`, `use Slot 2`, `use MediaPipe`), ALWAYS execute that exact requested engine (`runtime.segmentSam` for EdgeSAM/SAM/Slot 1/Slot 2; `runtime.segmentMediaPipe` for MediaPipe).",
        "1. Choose `runtime.segmentSam(frame, Math.min(width, 720), Math.min(height, 720), {}, 0.14)` (Custom Slot 1 / Slot 2 / Built-in EdgeSAM) by default when:",
        "   - Clean subject background removal (`remove background`, `keep only my body`, `isolate subject`, `cutout`) or high-definition hair/clothing edges are needed.",
        "   - Optional Custom Slot 1 (Universal Matte/SAM) or Slot 2 (Video Tracking) models are loaded (both route automatically through `segmentSam`).",
        "   - The cutout target is NON-HUMAN (cars, motorcycles, pianos, guitars, pets, shoes, anime characters, products) or a single isolated person holding complex accessories.",
        "2. Choose MediaPipe (`runtime.segmentMediaPipe`) when:",
        "   - Explicitly requested by the user prompt (`use MediaPipe`).",
        "   - Fast multi-person crowd tracking or depth-behind-crowds is required without a custom slot model.",
        "3. BACKGROUND REMOVAL CONTRACT: Whenever removing a background, NEVER draw the unmasked original video `frame` onto `ctx` behind the cutout! Draw a clean solid/gradient/stylized backdrop first, then draw the transparent `cutout` canvas directly so original RGB subject details remain intact (not a black silhouette).",
        "4. Log your chosen engine (`maskEngine: edgesam` or `maskEngine: mediapipe`) clearly in `[LOG]` lines and execute the matching primitive on the very first generation pass!"
    ).joinToString("\n")

    val QR_INSTRUCTION_PROMPT_DIRECTIVE: String = listOf(
        "QR SHARING USER SETUP INSTRUCTIONS (CRITICAL WHEN QR MODE IS ENABLED):",
        "When generating for QR sharing, precede your ===JSON_RESULT=== block with an ===INSTRUCTION_RESULT=== block providing a concise, 3-5 line setup guide for User 2:",
        "- Line 1: Step 1 Reference requirement (e.g. 'Reference Video: Skip Step 1 (or upload reference if matching timing)').",
        "- Line 2: Step 2A Media count & types (e.g. 'Media Clips: Upload 4 to 6 portrait photos' or 'Upload 1 main video clip').",
        "- Line 3: Audio requirements (e.g. 'Audio Track: Optional custom music or beat-synced track').",
        "- Line 4: Result summary (1 short sentence describing the visual presentation/animation).",
        "Format:",
        "===INSTRUCTION_RESULT===",
        "• Reference: Skip Step 1 (not needed)",
        "• Media: Upload 6 portrait photos",
        "• Audio: Optional upbeat background music",
        "• Effect: 3D parallax tile grid with smooth camera panning",
        "===JSON_RESULT===",
        "{\"aspectWidth\": 9, \"aspectHeight\": 16, ...}",
        "===CODE_RESULT===",
        "async function init(clips) { ... }"
    ).joinToString("\n")
}