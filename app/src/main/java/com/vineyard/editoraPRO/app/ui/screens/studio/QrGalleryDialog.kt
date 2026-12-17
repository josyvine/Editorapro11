package com.vineyard.editoraPRO.app.ui.screens.studio

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vineyard.editoraPRO.app.data.model.SavedQrScriptEntry
import com.vineyard.editoraPRO.app.domain.share.QrBitmapCodec
import com.vineyard.editoraPRO.app.ui.components.PillTone
import com.vineyard.editoraPRO.app.ui.components.StatusPill
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentCyan
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface2
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextMuted
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * File-manager-style QR Gallery Grid & Full Detail Viewer opened from the middle QR icon
 * in the No-API Mode toolbar. Displays saved QR cards cleanly without raw script clutter,
 * and allows inspecting bundled instructions, downloading PNGs, sharing, or deleting.
 */
@Composable
fun QrGalleryDialog(
    entries: List<SavedQrScriptEntry>,
    selectedEntry: SavedQrScriptEntry?,
    onSelectEntry: (SavedQrScriptEntry?) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
    onDownloadToGallery: (SavedQrScriptEntry) -> Unit,
    onGetShareUri: (SavedQrScriptEntry) -> Uri?,
    modifier: Modifier = Modifier
) {
    Dialog(
        onDismissRequest = {
            if (selectedEntry != null) {
                onSelectEntry(null)
            } else {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = modifier
                .fillMaxWidth(0.95f)
                .heightIn(min = 320.dp, max = 640.dp)
                .testTag("qr_gallery_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = EditoraSurface,
            border = BorderStroke(1.dp, EditoraBorder),
            shadowElevation = 16.dp
        ) {
            if (selectedEntry == null) {
                QrGridContent(
                    entries = entries,
                    onSelectEntry = { onSelectEntry(it) },
                    onDismiss = onDismiss
                )
            } else {
                QrDetailContent(
                    entry = selectedEntry,
                    onBack = { onSelectEntry(null) },
                    onDelete = { onDelete(selectedEntry.id) },
                    onDownloadToGallery = { onDownloadToGallery(selectedEntry) },
                    onGetShareUri = { onGetShareUri(selectedEntry) }
                )
            }
        }
    }
}

@Composable
private fun QrGridContent(
    entries: List<SavedQrScriptEntry>,
    onSelectEntry: (SavedQrScriptEntry) -> Unit,
    onDismiss: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // ---- Header ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.QrCode2,
                contentDescription = null,
                tint = EditoraAccentCyan,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "QR Preset Gallery",
                    color = EditoraTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Tap any QR tile to open, download, or share",
                    color = EditoraTextMuted,
                    fontSize = 11.sp
                )
            }
            StatusPill(
                text = "${entries.size} QR${if (entries.size == 1) "" else "s"}",
                tone = if (entries.isNotEmpty()) PillTone.READY else PillTone.NEUTRAL
            )
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("qr_gallery_close_btn")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close QR Gallery",
                    tint = EditoraTextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = EditoraBorder)

        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.QrCode2,
                    contentDescription = null,
                    tint = EditoraTextMuted.copy(alpha = 0.5f),
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = "No QR Presets Saved Yet",
                    color = EditoraTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Keep QR Hub ON and run 'AI Plan & Generate Live Edit' or 'Run Offline' to automatically create shareable QR cards here.",
                    color = EditoraTextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            ) {
                items(entries, key = { it.id }) { entry ->
                    QrThumbnailTile(
                        entry = entry,
                        onClick = { onSelectEntry(entry) }
                    )
                }
            }
        }
    }
}

@Composable
private fun QrThumbnailTile(
    entry: SavedQrScriptEntry,
    onClick: () -> Unit
) {
    val thumbBmp by produceState<Bitmap?>(initialValue = null, entry.id, entry.qrPayload) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                QrBitmapCodec.generateQrThumbnailBitmap(entry.qrPayload, sizePx = 360)
            }.getOrNull()
        }
    }
    val dateLabel = remember(entry.createdAtMs) {
        SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(entry.createdAtMs))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("qr_tile_${entry.id}"),
        shape = RoundedCornerShape(12.dp),
        color = EditoraSurface2,
        border = BorderStroke(1.dp, EditoraBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = entry.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.QrCode2,
                        contentDescription = null,
                        tint = Color.Gray,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Text(
                text = entry.title,
                color = EditoraTextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.sourceLabel,
                    color = EditoraAccentCyan,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = dateLabel,
                    color = EditoraTextMuted,
                    fontSize = 9.5.sp
                )
            }
        }
    }
}

@Composable
private fun QrDetailContent(
    entry: SavedQrScriptEntry,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onDownloadToGallery: () -> Unit,
    onGetShareUri: () -> Uri?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val cardBmp by produceState<Bitmap?>(initialValue = null, entry.id, entry.qrPayload) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                QrBitmapCodec.generateQrCardBitmap(
                    payload = entry.qrPayload,
                    title = entry.title,
                    subtitle = entry.sourceLabel
                )
            }.getOrNull()
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // ---- Detail Header ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(38.dp)
                    .testTag("qr_detail_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to QR Gallery",
                    tint = EditoraAccentCyan,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    color = EditoraTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entry.sourceLabel,
                    color = EditoraAccentCyan,
                    fontSize = 11.sp
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(38.dp)
                    .testTag("qr_detail_delete_btn")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "Delete QR entry",
                    tint = Color(0xFFEF4444),
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = EditoraBorder)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---- Full Branded QR Card Preview ----
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = cardBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Shareable QR Code for ${entry.title}",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Rendering QR...",
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // ---- Bundled User 2 Instructions Preview ----
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = EditoraSurface2,
                border = BorderStroke(1.dp, EditoraBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Included User Instructions (Shown on Scan)",
                        color = EditoraAccentCyan,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = entry.instruction,
                        color = EditoraTextMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }

            // ---- Download & Share Actions ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDownloadToGallery)
                        .testTag("qr_detail_download_btn"),
                    shape = RoundedCornerShape(10.dp),
                    color = EditoraAccentCyan.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, EditoraAccentCyan)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileDownload,
                            contentDescription = "Download QR PNG",
                            tint = EditoraAccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Download",
                            color = EditoraTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) { onGetShareUri() }
                                if (uri != null) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, "editoraPRO QR Preset: ${entry.title}")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share QR Preset"))
                                }
                            }
                        }
                        .testTag("qr_detail_share_btn"),
                    shape = RoundedCornerShape(10.dp),
                    color = EditoraSurface2,
                    border = BorderStroke(1.dp, EditoraBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share QR PNG",
                            tint = EditoraAccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Share QR",
                            color = EditoraTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}