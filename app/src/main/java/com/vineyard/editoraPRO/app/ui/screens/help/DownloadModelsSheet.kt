package com.vineyard.editoraPRO.app.ui.screens.help

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vineyard.editoraPRO.app.data.model.ModelDownloadTier
import com.vineyard.editoraPRO.app.data.model.SupportedVisionModelCatalog
import com.vineyard.editoraPRO.app.data.model.SupportedVisionModelEntry
import com.vineyard.editoraPRO.app.data.model.VisionModelCategory
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccent
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentCyan
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentIndigo
import com.vineyard.editoraPRO.app.ui.theme.EditoraSuccessGreen
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface2
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextMuted
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary

private enum class DownloadFilterTab(val label: String) {
    ALL("All"),
    SLOT1_MATTING("Part A (.onnx)"),
    SLOT2_SAM("Part B (.zip)")
}

/**
 * Curated Download Hub inside Help tab listing all supported Slot 1 & Slot 2 vision models
 * ordered from Lite to Upgraded. Raw URLs stay hidden behind friendly model buttons and
 * always open externally in the user's device browser (Chrome, Opera, etc.) — never a WebView.
 */
@Composable
fun DownloadModelsSheet(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedFilter by rememberSaveable { mutableStateOf(DownloadFilterTab.ALL) }
    var expandedModelId by rememberSaveable { mutableStateOf<String?>(null) }

    val visibleCategories = when (selectedFilter) {
        DownloadFilterTab.ALL -> listOf(
            VisionModelCategory.ONE_STAGE_MATTING,
            VisionModelCategory.PROMPTABLE_SAM
        )
        DownloadFilterTab.SLOT1_MATTING -> listOf(VisionModelCategory.ONE_STAGE_MATTING)
        DownloadFilterTab.SLOT2_SAM -> listOf(VisionModelCategory.PROMPTABLE_SAM)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- Top Navigation Header ----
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
                        onClick = onBack,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("download_models_back_btn")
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
                        text = "Download Vision Models",
                        color = EditoraTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Slot 1 & Slot 2 (Lite → Upgraded) • Opens in browser",
                        color = EditoraTextMuted,
                        fontSize = 11.5.sp
                    )
                }
            }
        }

        // ---- Slot Usage & Compatibility Note Card ----
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = EditoraSurface,
            border = BorderStroke(1.dp, EditoraBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = EditoraAccentCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Slot Rules & How to Import",
                        color = EditoraTextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                SupportedVisionModelCatalog.slotNotes.forEachIndexed { idx, line ->
                    val isWarning = idx == SupportedVisionModelCatalog.slotNotes.lastIndex
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            color = if (isWarning) Color(0xFFF59E0B) else EditoraAccentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text(
                            text = line,
                            color = if (isWarning) Color(0xFFFBBF24) else EditoraTextMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
                Text(
                    text = "After downloading via browser, import the .onnx or .zip inside Settings → 2B. Render & Vision → Slot 1 / Slot 2.",
                    color = EditoraAccentCyan,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        // ---- Filter Tabs ----
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = EditoraSurface,
            border = BorderStroke(1.dp, EditoraBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DownloadFilterTab.entries.forEach { tab ->
                    val isSelected = selectedFilter == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) EditoraAccent.copy(alpha = 0.20f) else Color.Transparent)
                            .clickable { selectedFilter = tab }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            color = if (isSelected) EditoraAccentCyan else EditoraTextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // ---- Categorized Expandable Model Cards ----
        visibleCategories.forEach { category ->
            val models = SupportedVisionModelCatalog.entries.filter { it.category == category }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = EditoraSurface2,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = category.title,
                            color = EditoraAccentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = category.subtitle,
                            color = EditoraTextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }

                models.forEach { entry ->
                    val isExpanded = expandedModelId == entry.id
                    ModelDownloadItemCard(
                        entry = entry,
                        isExpanded = isExpanded,
                        onToggleExpand = {
                            expandedModelId = if (isExpanded) null else entry.id
                        },
                        onLaunchUrl = { url ->
                            openInExternalBrowser(context, url)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelDownloadItemCard(
    entry: SupportedVisionModelEntry,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onLaunchUrl: (String) -> Unit
) {
    val tierColor = when (entry.tier) {
        ModelDownloadTier.LITE -> EditoraSuccessGreen
        ModelDownloadTier.MEDIUM -> EditoraAccentCyan
        ModelDownloadTier.HIGH -> EditoraAccentIndigo
        ModelDownloadTier.UPGRADED -> EditoraAccent
        ModelDownloadTier.SERVER_ONLY -> Color(0xFFEF4444)
    }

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
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = tierColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, tierColor.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = entry.tierBadge,
                                color = tierColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = entry.slotRecommendation,
                            color = EditoraTextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Text(
                        text = entry.name,
                        color = EditoraTextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = entry.sizeAndRes,
                        color = EditoraTextMuted,
                        fontSize = 11.5.sp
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

                    Text(
                        text = "Best For: ${entry.bestFor}",
                        color = EditoraTextPrimary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Text(
                        text = "Calibration: ${entry.calibrationNote}",
                        color = EditoraAccentCyan,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )

                    if (entry.loginRequired) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = entry.loginDetail ?: "Login & license agreement required on HuggingFace.",
                                    color = Color(0xFFFDE68A),
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }

                    if (!entry.ramWarning.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFEF4444).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = Color(0xFFF87171),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = entry.ramWarning,
                                    color = Color(0xFFFECACA),
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }

                    // Friendly Download / Repo Buttons (Redirects strictly to External Browser; hides raw URL)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        entry.actions.forEach { action ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onLaunchUrl(action.url) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (action.isRepoPage) EditoraSurface2 else EditoraAccentCyan.copy(alpha = 0.14f),
                                border = BorderStroke(
                                    1.dp,
                                    if (action.isRepoPage) EditoraBorder else EditoraAccentCyan.copy(alpha = 0.45f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (action.isRepoPage) {
                                            Icons.AutoMirrored.Outlined.OpenInNew
                                        } else {
                                            Icons.Outlined.FileDownload
                                        },
                                        contentDescription = null,
                                        tint = if (action.isRepoPage) EditoraTextPrimary else EditoraAccentCyan,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = action.label,
                                        color = EditoraTextPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                        contentDescription = "Open in external browser",
                                        tint = EditoraTextMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openInExternalBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(
            context,
            "No external browser found to open this link.",
            Toast.LENGTH_SHORT
        ).show()
    }
}