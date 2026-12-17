package com.vineyard.editoraPRO.app.ui.screens.studio

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vineyard.editoraPRO.app.data.model.AppState
import com.vineyard.editoraPRO.app.data.model.MaskPinMode
import com.vineyard.editoraPRO.app.data.model.OutputMode
import com.vineyard.editoraPRO.app.data.model.ProcessStatus
import com.vineyard.editoraPRO.app.ui.components.CardStepHeader
import com.vineyard.editoraPRO.app.ui.components.EditoraButton
import com.vineyard.editoraPRO.app.ui.components.EditoraButtonTone
import com.vineyard.editoraPRO.app.ui.components.EditoraCard
import com.vineyard.editoraPRO.app.ui.components.EditoraTextField
import com.vineyard.editoraPRO.app.ui.components.ExoVideoPreview
import com.vineyard.editoraPRO.app.ui.components.InteractiveMaskCanvas
import com.vineyard.editoraPRO.app.ui.components.LiveProcessMonitor
import com.vineyard.editoraPRO.app.ui.components.PillTone
import com.vineyard.editoraPRO.app.ui.components.ShimmerProgressTrack
import com.vineyard.editoraPRO.app.ui.components.VideoScrubber
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccent
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentCyan
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSuccessGreen
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextMuted
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary
import com.vineyard.editoraPRO.app.ui.theme.EditoraWarn
import com.vineyard.editoraPRO.app.ui.theme.EditoraWarnText

@Composable
fun Step3ExportPane(
    state: AppState,
    onSeek: (Float) -> Unit,
    onTogglePlayPause: () -> Unit,
    onQaFeedbackChanged: (String) -> Unit,
    onRunManualAutoFix: () -> Unit,
    onCancelStage3: () -> Unit,
    onExportVideo: () -> Unit,
    onSaveToGallery: () -> Unit,
    onPreviousStep: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onBuildPreviewProxy: () -> Unit = {},
    onCancelPreviewProxy: () -> Unit = {},
    onCancelExport: () -> Unit = {},
    onToggleUseProxyPlayer: (Boolean) -> Unit = {},
    onExoPositionChanged: (Float) -> Unit = {},
    onExoPlayingChanged: (Boolean) -> Unit = {},
    onToggleMaskEditMode: () -> Unit = {},
    onSetMaskPinMode: (MaskPinMode) -> Unit = {},
    onAddMaskPin: (Float, Float) -> Unit = { _, _ -> },
    onUndoMaskPin: () -> Unit = {},
    onClearMaskPins: () -> Unit = {},
    onExportImage: () -> Unit = {},
    onSaveImageToGallery: () -> Unit = {},
    onExportVideoWithWatermark: (Boolean) -> Unit = {},
    onExportImageWithWatermark: (Boolean) -> Unit = {},
    onWatchAdForCleanExports: (Activity, OutputMode?) -> Unit = { _, _ -> },
    onPreloadRewardedAd: () -> Unit = {},
    onOptimizeBackgroundExport: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val isQaRunning = state.stage3Monitor.status == ProcessStatus.RUNNING
    val isHeavyJobBusy = state.isExporting || state.isBuildingPreviewProxy
    val isImageMode = state.outputMode == OutputMode.IMAGE
    var showWatermarkChoiceDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.isRenderReady, state.cleanExportCredits) {
        if (state.isRenderReady && state.cleanExportCredits == 0 && !state.isRewardedAdReady && !state.isRewardedAdLoading) {
            onPreloadRewardedAd()
        }
    }

    val ratio = (state.canvasWidth.toFloat() / state.canvasHeight.coerceAtLeast(1).toFloat())
        .coerceIn(0.45f, 2.2f)
    val stageHeight = when {
        ratio < 0.85f -> 290.dp
        ratio > 1.25f -> 195.dp
        else -> 240.dp
    }

    val playableFile = if (!isImageMode && state.useVideoProxyPlayer && !state.isMaskEditActive) {
        (state.exportedVideoFile ?: state.cachedRenderedMp4File ?: state.previewProxyFile)
            ?.takeIf { it.exists() && it.length() > 1024L }
    } else {
        null
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EditoraCard {
            CardStepHeader(
                stepNumber = "3",
                title = if (isImageMode) "AI Image Output" else "AI Render Output",
                pillText = when {
                    state.isMaskEditActive -> "Mask Touch-Up Mode"
                    !state.isRenderReady -> "Waiting"
                    isImageMode -> "${state.canvasWidth}x${state.canvasHeight} • ${state.targetImageFormat.label}"
                    playableFile != null -> "${state.canvasWidth}x${state.canvasHeight} • Smooth MP4"
                    else -> "${state.canvasWidth}x${state.canvasHeight} Ready"
                },
                pillTone = if (state.isMaskEditActive) PillTone.WARN else if (state.isRenderReady) PillTone.READY else PillTone.NEUTRAL,
                pillTag = "render_badge"
            )

            // Composite Frame Canvas Stage (Switches to InteractiveMaskCanvas when Fix Mask is active!)
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isMaskEditActive) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Mask Edit Toolbar (+ Add / - Erase, Undo, Done)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EditoraButton(
                                text = "+ Add",
                                onClick = { onSetMaskPinMode(MaskPinMode.INCLUDE) },
                                tone = if (state.maskPinMode == MaskPinMode.INCLUDE) EditoraButtonTone.SUCCESS else EditoraButtonTone.SECONDARY,
                                testTag = "mask_mode_include_btn",
                                modifier = Modifier.weight(1f)
                            )
                            EditoraButton(
                                text = "- Erase",
                                onClick = { onSetMaskPinMode(MaskPinMode.EXCLUDE) },
                                tone = if (state.maskPinMode == MaskPinMode.EXCLUDE) EditoraButtonTone.DANGER else EditoraButtonTone.SECONDARY,
                                testTag = "mask_mode_exclude_btn",
                                modifier = Modifier.weight(1f)
                            )
                            EditoraButton(
                                text = "Undo (${state.maskCorrectionPins.size})",
                                onClick = onUndoMaskPin,
                                tone = EditoraButtonTone.SECONDARY,
                                enabled = state.maskCorrectionPins.isNotEmpty() && !state.isProcessingMaskPin,
                                testTag = "mask_undo_btn"
                            )
                            EditoraButton(
                                text = "Done",
                                onClick = onToggleMaskEditMode,
                                tone = EditoraButtonTone.PRIMARY,
                                testTag = "mask_done_btn"
                            )
                        }

                        if (state.maskCorrectionPins.isNotEmpty()) {
                            EditoraButton(
                                text = "Clear All (${state.maskCorrectionPins.size})",
                                onClick = onClearMaskPins,
                                tone = EditoraButtonTone.SECONDARY,
                                enabled = !state.isProcessingMaskPin,
                                testTag = "mask_clear_btn",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Box(
                            modifier = Modifier
                                .heightIn(min = 180.dp, max = 320.dp)
                                .aspectRatio(ratio)
                                .testTag("interactive_mask_stage"),
                            contentAlignment = Alignment.Center
                        ) {
                            InteractiveMaskCanvas(
                                previewBitmap = state.previewFrame,
                                pinMode = state.maskPinMode,
                                brushRadiusNorm = state.maskBrushRadiusNorm,
                                activePins = state.maskCorrectionPins,
                                currentTimeSec = state.currentTimeSec,
                                onTapAddPin = onAddMaskPin,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Text(
                            text = when {
                                state.isProcessingMaskPin -> "Sampling raw frame & applying mask fix..."
                                state.maskPinMode == MaskPinMode.INCLUDE ->
                                    "Pinch to zoom, tap once on missed finger/toe/edge. Tap Done when finished marking."
                                else ->
                                    "Pinch to zoom, tap once on stray background sliver. Tap Done when finished marking."
                            },
                            color = EditoraAccentCyan,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else if (!isImageMode && playableFile != null) {
                    ExoVideoPreview(
                        uri = Uri.fromFile(playableFile),
                        testTag = "render_preview_stage",
                        height = stageHeight,
                        modifier = Modifier.aspectRatio(ratio),
                        externalIsPlaying = state.isPlaying,
                        externalSeekSec = state.currentTimeSec,
                        loopPlayback = false,
                        useBuiltInController = false,
                        onPositionChanged = onExoPositionChanged,
                        onPlayingChanged = onExoPlayingChanged
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 160.dp, max = 300.dp)
                            .aspectRatio(ratio)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black)
                            .border(1.dp, EditoraBorder, RoundedCornerShape(12.dp))
                            .testTag("render_preview_stage"),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = state.previewFrame
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = if (isImageMode) "AI Rendered Output Image" else "AI Rendered Output Frame",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Movie,
                                    contentDescription = "Preview Placeholder",
                                    tint = EditoraTextMuted,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = if (isImageMode) "Generate an edit in Step 2 to preview image" else "Generate an edit in Step 2 to preview",
                                    color = EditoraTextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                // Scrubber is shown in Video Mode; hidden in Image Mode
                if (!isImageMode) {
                    VideoScrubber(
                        currentTimeSec = state.currentTimeSec,
                        totalDurationSec = state.totalDurationSec,
                        enabled = state.isRenderReady && (playableFile != null || !isHeavyJobBusy),
                        onSeek = onSeek
                    )
                }
            }

            // Fix Mask Touch-Up Button + Unbaked Edits Reminder Banner
            AnimatedVisibility(visible = state.isRenderReady && !state.isMaskEditActive) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EditoraButton(
                        text = if (state.maskCorrectionPins.isNotEmpty())
                            "Fix Mask (Touch-Up Active: ${state.maskCorrectionPins.size} circle(s))"
                        else
                            "Fix Mask (Tap to touch up missed fingers/toes)",
                        onClick = onToggleMaskEditMode,
                        tone = if (state.maskCorrectionPins.isNotEmpty()) EditoraButtonTone.PRIMARY else EditoraButtonTone.SECONDARY,
                        enabled = !isHeavyJobBusy,
                        testTag = "fix_mask_toggle_btn",
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (state.hasUnbakedMaskEdits && !isHeavyJobBusy) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = EditoraAccentCyan.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, EditoraAccentCyan.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = if (isImageMode) {
                                    "Mask circles updated (${state.maskCorrectionPins.size} active). Tap Export ${state.targetImageFormat.label} to bake into the final image."
                                } else {
                                    "Mask circles updated (${state.maskCorrectionPins.size} active). Mark any other spots first, then tap Build/Rebuild Smooth Preview or Export Video once at the end to bake into MP4."
                                },
                                color = EditoraAccentCyan,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // Clean Export Credits / Watermark Status Strip
            AnimatedVisibility(visible = state.isRenderReady && !state.isMaskEditActive && state.cleanExportCredits > 0) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = EditoraSuccessGreen.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, EditoraSuccessGreen.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = EditoraSuccessGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Clean Export Unlocked: ${state.cleanExportCredits} watermark-free export${if (state.cleanExportCredits == 1) "" else "s"} remaining",
                            color = EditoraSuccessGreen,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // OEM Background CPU Optimization Strip (only shown when OS battery throttling is active)
            AnimatedVisibility(
                visible = !isImageMode && state.isRenderReady && !state.isMaskEditActive && !state.isIgnoringBatteryOptimizations
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("battery_optimization_banner"),
                    shape = RoundedCornerShape(10.dp),
                    color = EditoraWarn.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, EditoraWarn.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = EditoraWarnText,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Battery saver may throttle export speed when minimized.",
                            color = EditoraWarnText,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        EditoraButton(
                            text = "Boost Speed",
                            onClick = onOptimizeBackgroundExport,
                            tone = EditoraButtonTone.WARN,
                            testTag = "optimize_background_export_button"
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isImageMode) {
                    // Image Mode Action Button
                    EditoraButton(
                        text = when {
                            state.isExporting -> "Exporting..."
                            state.cleanExportCredits > 0 -> "Clean Export ${state.targetImageFormat.label} (${state.cleanExportCredits} left)"
                            else -> "Export ${state.targetImageFormat.label}"
                        },
                        onClick = {
                            if (state.cleanExportCredits > 0) {
                                onExportImage()
                            } else {
                                onPreloadRewardedAd()
                                showWatermarkChoiceDialog = true
                            }
                        },
                        tone = EditoraButtonTone.SUCCESS,
                        enabled = state.isRenderReady && !state.isMaskEditActive && !isHeavyJobBusy,
                        testTag = "export_image_button",
                        modifier = Modifier.weight(1f)
                    )
                    if (state.isExporting) {
                        EditoraButton(
                            text = "Stop",
                            onClick = onCancelExport,
                            tone = EditoraButtonTone.DANGER,
                            testTag = "cancel_export_button"
                        )
                    }
                } else {
                    // Video Mode Action Buttons
                    EditoraButton(
                        text = if (state.isPlaying) "Pause Preview" else "Play Preview",
                        onClick = onTogglePlayPause,
                        tone = EditoraButtonTone.SECONDARY,
                        enabled = state.isRenderReady && !state.isMaskEditActive && (playableFile != null || !isHeavyJobBusy),
                        testTag = "play_pause_button",
                        modifier = Modifier.weight(1f)
                    )
                    EditoraButton(
                        text = when {
                            state.isExporting -> "Exporting..."
                            state.cleanExportCredits > 0 -> "Clean Export (${state.cleanExportCredits} left)"
                            else -> "Export Video"
                        },
                        onClick = {
                            if (state.cleanExportCredits > 0) {
                                onExportVideo()
                            } else {
                                onPreloadRewardedAd()
                                showWatermarkChoiceDialog = true
                            }
                        },
                        tone = EditoraButtonTone.SUCCESS,
                        enabled = state.isRenderReady && !state.isMaskEditActive && !isHeavyJobBusy,
                        testTag = "export_video_button",
                        modifier = Modifier.weight(1f)
                    )
                    if (state.isExporting) {
                        EditoraButton(
                            text = "Stop",
                            onClick = onCancelExport,
                            tone = EditoraButtonTone.DANGER,
                            testTag = "cancel_export_button"
                        )
                    }
                }
            }

            // Smooth Playable Preview Proxy Builder / Player Switcher (Video Mode Only)
            AnimatedVisibility(visible = !isImageMode && state.isRenderReady && !state.isMaskEditActive) {
                val hasAnyCachedMp4 = (state.exportedVideoFile ?: state.cachedRenderedMp4File ?: state.previewProxyFile)
                    ?.let { it.exists() && it.length() > 1024L } == true
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (state.isBuildingPreviewProxy) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.previewProxyStatusText.ifBlank { "Building smooth preview..." },
                                color = EditoraTextMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            EditoraButton(
                                text = "Stop",
                                onClick = onCancelPreviewProxy,
                                tone = EditoraButtonTone.DANGER,
                                testTag = "cancel_proxy_button"
                            )
                        }
                        if (state.exportFrameText.isNotBlank() || state.exportEtaText.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = state.exportFrameText,
                                    color = EditoraTextMuted,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = state.exportEtaText,
                                    color = EditoraTextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        ShimmerProgressTrack(
                            progress = state.previewProxyProgress,
                            isActive = true
                        )
                    } else if (!hasAnyCachedMp4 && !state.isExporting) {
                        EditoraButton(
                            text = "Build Smooth Preview (Fast 15fps MP4)",
                            onClick = onBuildPreviewProxy,
                            tone = EditoraButtonTone.SECONDARY,
                            testTag = "build_preview_proxy_button",
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (hasAnyCachedMp4 && !state.isExporting) {
                        if (state.hasUnbakedMaskEdits) {
                            EditoraButton(
                                text = "Rebuild Smooth Preview (Bake Mask Edits)",
                                onClick = onBuildPreviewProxy,
                                tone = EditoraButtonTone.WARN,
                                testTag = "rebuild_preview_proxy_button",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        EditoraButton(
                            text = if (state.useVideoProxyPlayer) {
                                "Player Mode: Smooth MP4 (Tap for Frame Scrub)"
                            } else {
                                "Player Mode: Frame Scrub (Tap for Smooth MP4)"
                            },
                            onClick = { onToggleUseProxyPlayer(!state.useVideoProxyPlayer) },
                            tone = EditoraButtonTone.SECONDARY,
                            testTag = "toggle_player_mode_button",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // On-Demand Visual QA / Auto-Fix Box (Works for both Video and Image!)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = EditoraAccent.copy(alpha = 0.06f),
                border = BorderStroke(1.dp, EditoraAccent.copy(alpha = 0.24f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(9.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditoraTextField(
                            value = state.qaFeedbackInput,
                            onValueChange = onQaFeedbackChanged,
                            placeholder = if (isImageMode) {
                                "Describe what to fix or refine in this image (e.g. 'Clean up hair cutout, transparent background')"
                            } else {
                                "Describe what to fix or add (e.g. 'Resize image per tile grid size, add a piano')"
                            },
                            testTag = "qa_feedback_input",
                            modifier = Modifier.weight(1f)
                        )
                        EditoraButton(
                            text = "AI Auto-Fix",
                            onClick = onRunManualAutoFix,
                            tone = EditoraButtonTone.WARN,
                            enabled = state.isRenderReady && !isQaRunning && !isHeavyJobBusy,
                            testTag = "fix_render_button"
                        )
                        if (isQaRunning) {
                            EditoraButton(
                                text = "Stop",
                                onClick = onCancelStage3,
                                tone = EditoraButtonTone.DANGER,
                                testTag = "cancel_stage3_button"
                            )
                        }
                    }

                    LiveProcessMonitor(
                        state = state.stage3Monitor,
                        onSwitchModel = onNavigateToSettings,
                        testTagPrefix = "stage3"
                    )
                }
            }

            AnimatedVisibility(visible = state.isExporting) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = state.exportStatusText.ifBlank { "Rendering export..." },
                        color = EditoraTextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("export_status_text")
                    )
                    if (!isImageMode && (state.exportFrameText.isNotBlank() || state.exportEtaText.isNotBlank())) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = state.exportFrameText,
                                color = EditoraTextMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.testTag("export_frame_text")
                            )
                            Text(
                                text = state.exportEtaText,
                                color = EditoraTextMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.testTag("export_eta_text")
                            )
                        }
                    }
                    ShimmerProgressTrack(
                        progress = state.exportProgress,
                        isActive = true
                    )
                }
            }

            // Exported Image Output Card (Shown in Image Mode when image is exported)
            val outImageUri = state.exportedImageUri ?: state.exportedImageFile?.let { Uri.fromFile(it) }
            AnimatedVisibility(visible = isImageMode && outImageUri != null) {
                if (outImageUri != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("image_download_wrap"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 160.dp, max = 280.dp)
                                .aspectRatio(ratio)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black)
                                .border(1.dp, EditoraBorder, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            val imgBmp = state.previewFrame
                            if (imgBmp != null) {
                                Image(
                                    bitmap = imgBmp.asImageBitmap(),
                                    contentDescription = "Exported Image Preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EditoraButton(
                                text = if (state.isFastDownloadSaving) "Saving..." else "Download / Save ${state.targetImageFormat.label}",
                                onClick = onSaveImageToGallery,
                                tone = EditoraButtonTone.SUCCESS,
                                enabled = !state.isFastDownloadSaving,
                                testTag = "save_image_gallery_button",
                                modifier = Modifier.weight(1f)
                            )
                            EditoraButton(
                                text = "Share ${state.targetImageFormat.label}",
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = state.targetImageFormat.mimeType
                                        putExtra(Intent.EXTRA_STREAM, outImageUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Share Rendered Image")
                                    )
                                },
                                tone = EditoraButtonTone.SECONDARY,
                                testTag = "share_image_button",
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (state.isLastExportWatermarked && state.cleanExportCredits == 0 && !state.isExporting) {
                            EditoraButton(
                                text = if (state.isRewardedAdLoading) {
                                    "Loading Ad..."
                                } else {
                                    "Remove Watermark (Watch Ad → 3 Clean Exports)"
                                },
                                onClick = {
                                    activity?.let { onWatchAdForCleanExports(it, OutputMode.IMAGE) }
                                },
                                tone = EditoraButtonTone.PRIMARY,
                                enabled = !state.isRewardedAdLoading,
                                testTag = "remove_image_watermark_ad_button",
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Exported Video Output Card (Shown in Video Mode when MP4 is exported)
            val cachedExportFile = state.exportedVideoFile ?: state.cachedRenderedMp4File
            val outVideoUri = state.exportedVideoUri ?: cachedExportFile?.let { Uri.fromFile(it) }
            AnimatedVisibility(visible = !isImageMode && outVideoUri != null) {
                if (outVideoUri != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("download_wrap"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExoVideoPreview(
                            uri = outVideoUri,
                            testTag = "exported_video_preview",
                            height = 195.dp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EditoraButton(
                                text = if (state.isFastDownloadSaving) "Saving..." else "Download / Save MP4",
                                onClick = onSaveToGallery,
                                tone = EditoraButtonTone.SUCCESS,
                                enabled = !state.isFastDownloadSaving,
                                testTag = "save_movies_button",
                                modifier = Modifier.weight(1f)
                            )
                            EditoraButton(
                                text = "Share Video",
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "video/mp4"
                                        putExtra(Intent.EXTRA_STREAM, outVideoUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Share Rendered Video")
                                    )
                                },
                                tone = EditoraButtonTone.SECONDARY,
                                testTag = "share_video_button",
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (state.isLastExportWatermarked && state.cleanExportCredits == 0 && !state.isExporting) {
                            EditoraButton(
                                text = if (state.isRewardedAdLoading) {
                                    "Loading Ad..."
                                } else {
                                    "Remove Watermark (Watch Ad → 3 Clean Exports)"
                                },
                                onClick = {
                                    activity?.let { onWatchAdForCleanExports(it, OutputMode.VIDEO) }
                                },
                                tone = EditoraButtonTone.PRIMARY,
                                enabled = !state.isRewardedAdLoading,
                                testTag = "remove_video_watermark_ad_button",
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        EditoraButton(
            text = "← Previous: Edit Media",
            onClick = onPreviousStep,
            tone = EditoraButtonTone.SECONDARY,
            testTag = "step3_prev_button",
            modifier = Modifier.fillMaxWidth()
        )
    }

    // ---- Export Watermark Choice Dialog (Opt-In Rewarded Ad vs Free With Watermark) ----
    if (showWatermarkChoiceDialog) {
        AlertDialog(
            onDismissRequest = { showWatermarkChoiceDialog = false },
            containerColor = EditoraSurface,
            titleContentColor = EditoraTextPrimary,
            textContentColor = EditoraTextMuted,
            title = {
                Text(
                    text = if (isImageMode) "Export Image Options" else "Export Video Options",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = EditoraTextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose how you want to export your creation:",
                        fontSize = 13.sp,
                        color = EditoraTextMuted
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = EditoraAccentCyan.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, EditoraAccentCyan.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Watch 1 Short Ad → 3 Clean Exports",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = EditoraAccentCyan
                            )
                            Text(
                                text = "Removes the corner watermark for this export plus your next 2 exports.",
                                fontSize = 11.5.sp,
                                color = EditoraTextMuted
                            )
                        }
                    }
                    EditoraButton(
                        text = when {
                            state.isRewardedAdLoading -> "Loading Ad..."
                            state.isRewardedAdReady -> "Watch Ad (No Watermark + 3 Credits)"
                            else -> "Retry Ad (No Watermark + 3 Credits)"
                        },
                        onClick = {
                            showWatermarkChoiceDialog = false
                            activity?.let { onWatchAdForCleanExports(it, state.outputMode) }
                        },
                        tone = EditoraButtonTone.PRIMARY,
                        enabled = !state.isRewardedAdLoading,
                        testTag = "dialog_watch_ad_clean_export_button",
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.PlayCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    EditoraButton(
                        text = "Export with Watermark (Free)",
                        onClick = {
                            showWatermarkChoiceDialog = false
                            if (isImageMode) {
                                onExportImageWithWatermark(true)
                            } else {
                                onExportVideoWithWatermark(true)
                            }
                        },
                        tone = EditoraButtonTone.SECONDARY,
                        testTag = "dialog_export_with_watermark_button",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                EditoraButton(
                    text = "Cancel",
                    onClick = { showWatermarkChoiceDialog = false },
                    tone = EditoraButtonTone.SECONDARY,
                    testTag = "dialog_export_cancel_button"
                )
            }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}