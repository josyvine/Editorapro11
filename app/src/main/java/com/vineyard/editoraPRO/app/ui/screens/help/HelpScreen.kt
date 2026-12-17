package com.vineyard.editoraPRO.app.ui.screens.help

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vineyard.Editpro.app.BuildConfig
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentCyan
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface2
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextMuted
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary

private data class HelpGuideSection(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val details: List<String>
)

@Composable
fun HelpScreen(
    isSendingContact: Boolean,
    contactSubmitSuccess: Boolean,
    contactErrorMessage: String?,
    onResetContactState: () -> Unit,
    onSendContactMessage: (name: String, email: String, message: String) -> Unit,
    isHelpGuideOpen: Boolean = false,
    onSetHelpGuideOpen: (Boolean) -> Unit = {},
    isDownloadModelsOpen: Boolean = false,
    onSetDownloadModelsOpen: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var expandedSectionId by rememberSaveable { mutableStateOf<String?>("purpose") }
    var showContactDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(contactSubmitSuccess) {
        if (contactSubmitSuccess) {
            showContactDialog = false
            onResetContactState()
        }
    }

    val guideSections = remember {
        listOf(
            HelpGuideSection(
                id = "purpose",
                title = "A. What is editoraPRO & Purpose",
                subtitle = "On-device AI Video Director overview, goals, and workflow",
                icon = Icons.Outlined.AutoAwesome,
                details = listOf(
                    "What is editoraPRO: An Android AI Video Director that combines Gemini multimodal intelligence with a local QuickJS, HTML5 Canvas2D, OpenGL ES 3.0 shader, and 5-model Computer Vision engine.",
                    "Purpose of the App: Reverse-engineer reference edits (local videos or YouTube/Shorts) or turn creative prompts and your own media clips into beat-synced, visually verified, production-ready MP4 videos locally on your device.",
                    "3-Step Studio Flow: (1) Optional Reference Analysis → (2) Upload Media, Audio & Prompt (or run Offline Scripts) → (3) Preview, Touch-Up Masks, Visual QA & Hardware MP4 Export."
                )
            ),
            HelpGuideSection(
                id = "stage1",
                title = "B. Stage 1 — Reference Video Analysis",
                subtitle = "Analyze local videos or YouTube/Shorts URLs (or skip)",
                icon = Icons.Outlined.Movie,
                details = listOf(
                    "Upload Local Video: Select an MP4/MOV/WebM edit. editoraPRO probes dimensions & duration, decodes audio beats, detects visual scene cuts, and extracts a 5×5 storyboard plus a Cut & Beat Keyframe Sheet.",
                    "YouTube / Shorts URL: Paste a YouTube or Shorts link and tap Load so Gemini can inspect its pacing and mechanics directly.",
                    "Analyze Reference: Generates a structured Timeline Blueprint (JSON) and synthesizes reusable JS effect tools.",
                    "Skip Stage 1: Prefer Prompt-Only or Media + Prompt mode? Skip straight to Step 2."
                )
            ),
            HelpGuideSection(
                id = "stage2",
                title = "C. Stage 2 — Media, Audio & Prompts",
                subtitle = "Upload clips, beat-sync music, and use Offline No-API mode",
                icon = Icons.Outlined.Tune,
                details = listOf(
                    "Media & Audio (2A): Pick multiple images or videos, reorder or sort A→Z, and optionally attach a custom music track with automatic beat detection.",
                    "Options & Prompt (2B): Toggle audio track inclusion and Auto Visual QA & Self-Fix, enter creative notes, and tap AI Plan & Generate Live Edit.",
                    "Offline No-API Script Mode: Tap Copy AI Studio Prompt Pack to export a ready prompt + clip manifest for AI Studio Web, then paste or upload the returned script and tap Run Script Offline (No API)."
                )
            ),
            HelpGuideSection(
                id = "stage3",
                title = "D. Stage 3 — Preview & AI Auto-Fix",
                subtitle = "Smooth MP4 Proxy vs Frame Scrub and Blind Visual QA",
                icon = Icons.Outlined.AutoAwesome,
                details = listOf(
                    "Dual Preview Modes: Build a fast 480px Smooth MP4 Proxy for real-time ExoPlayer playback, or switch to Frame Scrub to inspect individual rendered frames with AudioTrack sync.",
                    "Blind Visual QA & Self-Fix: When enabled or triggered manually, Gemini inspects rendered storyboards and comparison frames (without seeing code) to score framing, layout, timing, effects, and color—and rewrites code automatically if improvements are needed.",
                    "Manual Auto-Fix: Type specific visual feedback in Step 3 and tap Run Auto-Fix anytime."
                )
            ),
            HelpGuideSection(
                id = "masking",
                title = "E. One-Tap Circle Mask Touch-Up",
                subtitle = "Interactive EdgeSAM & MediaPipe subject cutout refinement",
                icon = Icons.Outlined.TouchApp,
                details = listOf(
                    "5-Model Local Vision: Uses MediaPipe (DeepLab v3 + Selfie Multiclass), EfficientDet, and EdgeSAM ONNX locally on device.",
                    "Pinch-Zoom & Tap: Tap Fix Mask in Step 3, choose + Add (restore missed hands/clothes) or - Erase (remove background slivers), pinch to zoom up to 5×, scrub to any frame, and tap once.",
                    "Temporal Patch Tracking: Automatically tracks correction pins across nearby frames with color-aware edge snapping before final baking/export."
                )
            ),
            HelpGuideSection(
                id = "export",
                title = "F. Hardware MP4 Export & Gallery Save",
                subtitle = "Deterministic H.264 + AAC export and sharing",
                icon = Icons.Outlined.FileDownload,
                details = listOf(
                    "Hardware Surface Encoder: Export Full MP4 renders every frame deterministically via EGL/OpenGL surface encoding (H.264/AVC + 48 kHz stereo AAC-LC audio muxing).",
                    "Save & Share: Tap Download to save directly to Movies/editoraPRO via MediaStore, or Share to send the exported MP4 to other apps."
                )
            ),
            HelpGuideSection(
                id = "ailogic",
                title = "G. AI Logic & Crash Diagnostics",
                subtitle = "Inspect JSON blueprints, JS code, token costs, and logs",
                icon = Icons.Outlined.Code,
                details = listOf(
                    "Diagnostic Report: Copy or download a complete .txt report including reference metadata, logs, AI stream, blueprint JSON, tools JS, and pipeline JS.",
                    "Token Usage & Cost Ledger: View per-stage input, output, and thinking token counts alongside estimated USD cost and lifetime totals.",
                    "Live Monitor & Crash Recovery: Watch real-time AI thoughts and execution logs, or review recovered checkpoints if a heavy render process is interrupted."
                )
            ),
            HelpGuideSection(
                id = "settings",
                title = "H. Settings, Keys & Export Quality",
                subtitle = "Vertex AI vs AI Studio, Thinking Level, FPS & custom rates",
                icon = Icons.Outlined.Settings,
                details = listOf(
                    "Dual Providers: Switch between Google AI Studio (v1beta) and Vertex AI (Service Account JSON, OAuth token, or API key), manage multiple rotating keys, and fetch live models.",
                    "Quality & Thinking Controls: Adjust AI Thinking Level, Export FPS (24 or 30 FPS), and Max Canvas Edge (720p or 1080p).",
                    "Custom Pricing Overrides: Customize per-1M token input/output rates per model or toggle free-tier $0 cost mode."
                )
            )
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when {
            isHelpGuideOpen -> {
                // ---- Sub-View 1: A-to-Z Help Guide Dropdown Cards ----
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = EditoraSurface,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = EditoraSurface2,
                            border = BorderStroke(1.dp, EditoraBorder)
                        ) {
                            IconButton(
                                onClick = { onSetHelpGuideOpen(false) },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("help_guide_back_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back to Help menu",
                                    tint = EditoraAccentCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Help Guide (A to Z)",
                                color = EditoraTextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Tap any section below to expand details",
                                color = EditoraTextMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                guideSections.forEach { section ->
                    val isExpanded = expandedSectionId == section.id
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        color = EditoraSurface,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isExpanded) EditoraAccentCyan.copy(alpha = 0.45f) else EditoraBorder
                        )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedSectionId = if (isExpanded) null else section.id
                                    }
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = section.icon,
                                    contentDescription = null,
                                    tint = if (isExpanded) EditoraAccentCyan else EditoraTextMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = section.title,
                                        color = EditoraTextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = section.subtitle,
                                        color = EditoraTextMuted,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                                    tint = if (isExpanded) EditoraAccentCyan else EditoraTextMuted,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            AnimatedVisibility(
                                visible = isExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    HorizontalDivider(thickness = 1.dp, color = EditoraBorder)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    section.details.forEach { bullet ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text(
                                                text = "•",
                                                color = EditoraAccentCyan,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(end = 8.dp)
                                            )
                                            Text(
                                                text = bullet,
                                                color = EditoraTextMuted,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            isDownloadModelsOpen -> {
                // ---- Sub-View 2: Curated Slot 1 & Slot 2 Model Downloads Hub ----
                DownloadModelsSheet(
                    onBack = { onSetDownloadModelsOpen(false) }
                )
            }

            else -> {
                // ---- Option 1: Help (Opens A-to-Z Guide Dropdowns View) ----
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .testTag("help_open_guide_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = EditoraSurface,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSetHelpGuideOpen(true) }
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = EditoraAccentCyan.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, EditoraAccentCyan.copy(alpha = 0.35f))
                        ) {
                            Box(
                                modifier = Modifier.padding(9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                    contentDescription = null,
                                    tint = EditoraAccentCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Help",
                                color = EditoraTextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Step-by-step A-to-Z usage guide & features",
                                color = EditoraTextMuted,
                                fontSize = 12.sp
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Open Help guide",
                            tint = EditoraTextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // ---- Option 2: About editoraPRO ----
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = EditoraSurface,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = EditoraAccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "About editoraPRO",
                                color = EditoraTextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            color = EditoraTextMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Built with Kotlin, Coroutines, Jetpack Compose, QuickJS, OpenGL ES 3.0, MediaPipe & EdgeSAM for Android.",
                            color = EditoraTextMuted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )

                        HorizontalDivider(
                            thickness = 1.dp,
                            color = EditoraBorder,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Developer",
                                color = EditoraTextMuted,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Vineyard Tech",
                                color = EditoraAccentCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // ---- Option 3: Support & Feedback ----
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = EditoraSurface,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Support & Feedback",
                            color = EditoraAccentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onResetContactState()
                                    showContactDialog = true
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Email,
                                contentDescription = null,
                                tint = EditoraAccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Contact Us",
                                    color = EditoraTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Send a message, feedback, or bug report",
                                    color = EditoraTextMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = EditoraTextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // ---- Option 4: Download Models (Slot 1 & Slot 2 Cutout Hub) ----
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .testTag("help_open_download_models_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = EditoraSurface,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Vision Models (Slot 1 & Slot 2)",
                            color = EditoraAccentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSetDownloadModelsOpen(true) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FileDownload,
                                contentDescription = null,
                                tint = EditoraAccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Download",
                                    color = EditoraTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Supported Slot 1 & Slot 2 AI cutout models (.onnx / .zip)",
                                    color = EditoraTextMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "Open Download Models",
                                tint = EditoraTextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showContactDialog) {
        ContactUsDialog(
            isSending = isSendingContact,
            errorMessage = contactErrorMessage,
            onDismiss = {
                onResetContactState()
                showContactDialog = false
            },
            onSend = onSendContactMessage
        )
    }
}