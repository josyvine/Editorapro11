package com.vineyard.editoraPRO.app.ui.screens.studio

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.vineyard.editoraPRO.app.domain.share.QrScriptCodec
import com.vineyard.editoraPRO.app.ui.theme.EditoraAccentCyan
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface2
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextMuted
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-time CameraX QR Scanner overlay opened from the QR dropdown in ExternalScriptCard.
 * Safely wraps ML Kit initialization and falls back automatically to pure ZXing live YUV
 * decoding if ML Kit is unavailable on a device, eliminating startup NPE crashes.
 */
@Composable
fun QrScannerDialog(
    onQrScanned: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf("Align the editoraPRO QR code inside the frame") }
    var lastWarnMs by remember { mutableLongStateOf(0L) }
    var torchEnabled by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = modifier
                .fillMaxWidth(0.95f)
                .clip(RoundedCornerShape(18.dp))
                .testTag("qr_scanner_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = EditoraSurface,
            border = BorderStroke(1.dp, EditoraBorder),
            shadowElevation = 16.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ---- Header ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.QrCodeScanner,
                        contentDescription = null,
                        tint = EditoraAccentCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Scan Preset QR Code",
                        color = EditoraTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasCameraPermission && boundCamera?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                torchEnabled = next
                                boundCamera?.cameraControl?.enableTorch(next)
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                contentDescription = "Toggle Flashlight",
                                tint = if (torchEnabled) EditoraAccentCyan else EditoraTextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("qr_scanner_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close Scanner",
                            tint = EditoraTextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // ---- Camera Viewport or Permission Prompt ----
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        !hasCameraPermission -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CameraAlt,
                                    contentDescription = null,
                                    tint = EditoraAccentCyan,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = "Camera Permission Required",
                                    color = EditoraTextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Grant camera access to scan shared editoraPRO QR presets, or use 'Upload QR Image' from the QR dropdown to import a screenshot.",
                                    color = EditoraTextMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center
                                )
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            permissionLauncher.launch(Manifest.permission.CAMERA)
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = EditoraAccentCyan.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, EditoraAccentCyan)
                                ) {
                                    Text(
                                        text = "Grant Camera Permission",
                                        color = EditoraTextPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }

                        cameraError != null -> {
                            Text(
                                text = cameraError ?: "Camera unavailable",
                                color = Color(0xFFF87171),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(24.dp)
                            )
                        }

                        else -> {
                            CameraQrPreviewView(
                                onCameraBound = { boundCamera = it },
                                onCameraError = { cameraError = it },
                                onRawBarcode = { raw ->
                                    if (QrScriptCodec.decodePackage(raw) != null) {
                                        onQrScanned(raw)
                                        true
                                    } else {
                                        val now = System.currentTimeMillis()
                                        if (now - lastWarnMs > 1500L) {
                                            lastWarnMs = now
                                            statusText = "Not an editoraPRO preset QR — keep aiming at preset QR"
                                        }
                                        false
                                    }
                                }
                            )

                            // Viewfinder corner guides
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val boxSize = size.minDimension * 0.64f
                                val left = (size.width - boxSize) / 2f
                                val top = (size.height - boxSize) / 2f
                                val right = left + boxSize
                                val bottom = top + boxSize
                                val cornerLen = boxSize * 0.14f
                                val stroke = 4.dp.toPx()

                                drawRoundRect(
                                    color = Color.White.copy(alpha = 0.15f),
                                    topLeft = Offset(left, top),
                                    size = androidx.compose.ui.geometry.Size(boxSize, boxSize),
                                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
                                )

                                // Top-Left bracket
                                drawLine(EditoraAccentCyan, Offset(left, top + cornerLen), Offset(left, top), stroke, StrokeCap.Round)
                                drawLine(EditoraAccentCyan, Offset(left, top), Offset(left + cornerLen, top), stroke, StrokeCap.Round)
                                // Top-Right bracket
                                drawLine(EditoraAccentCyan, Offset(right - cornerLen, top), Offset(right, top), stroke, StrokeCap.Round)
                                drawLine(EditoraAccentCyan, Offset(right, top), Offset(right, top + cornerLen), stroke, StrokeCap.Round)
                                // Bottom-Left bracket
                                drawLine(EditoraAccentCyan, Offset(left, bottom - cornerLen), Offset(left, bottom), stroke, StrokeCap.Round)
                                drawLine(EditoraAccentCyan, Offset(left, bottom), Offset(left + cornerLen, bottom), stroke, StrokeCap.Round)
                                // Bottom-Right bracket
                                drawLine(EditoraAccentCyan, Offset(right - cornerLen, bottom), Offset(right, bottom), stroke, StrokeCap.Round)
                                drawLine(EditoraAccentCyan, Offset(right, bottom - cornerLen), Offset(right, bottom), stroke, StrokeCap.Round)
                            }
                        }
                    }
                }

                // ---- Footer Guidance ----
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = EditoraSurface2
                ) {
                    Text(
                        text = statusText,
                        color = EditoraTextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraQrPreviewView(
    onCameraBound: (Camera) -> Unit,
    onCameraError: (String) -> Unit,
    onRawBarcode: (String) -> Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val mlKitScanner = remember {
        runCatching {
            BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
            )
        }.getOrNull()
    }
    val zxingReader = remember { QRCodeReader() }
    val zxingHints = remember {
        mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8"
        )
    }
    val useZxingFallback = remember { AtomicBoolean(mlKitScanner == null) }
    val delivered = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        var providerRef: ProcessCameraProvider? = null

        cameraProviderFuture.addListener(
            {
                runCatching {
                    val provider = cameraProviderFuture.get()
                    providerRef = provider

                    val preview = Preview.Builder().build().apply {
                        surfaceProvider = previewView.surfaceProvider
                    }

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 960),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        if (delivered.get()) {
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        val activeScanner = if (useZxingFallback.get()) null else mlKitScanner
                        if (activeScanner == null) {
                            try {
                                val zxingText = decodeFrameWithZxing(imageProxy, zxingReader, zxingHints)
                                if (!zxingText.isNullOrBlank()) {
                                    mainExecutor.execute {
                                        if (!delivered.get() && onRawBarcode(zxingText)) {
                                            delivered.set(true)
                                        }
                                    }
                                }
                            } finally {
                                imageProxy.close()
                            }
                            return@setAnalyzer
                        }

                        val mediaImage = imageProxy.image
                        if (mediaImage == null) {
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        val inputImage = runCatching {
                            InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                        }.getOrNull()

                        if (inputImage == null) {
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        runCatching {
                            activeScanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    if (delivered.get()) return@addOnSuccessListener
                                    val raw = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                                    if (!raw.isNullOrBlank()) {
                                        mainExecutor.execute {
                                            if (!delivered.get() && onRawBarcode(raw)) {
                                                delivered.set(true)
                                            }
                                        }
                                    }
                                }
                                .addOnFailureListener {
                                    useZxingFallback.set(true)
                                }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                }
                        }.onFailure {
                            useZxingFallback.set(true)
                            imageProxy.close()
                        }
                    }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                    onCameraBound(camera)
                }.onFailure { err ->
                    onCameraError("Unable to start camera: ${err.message}")
                }
            },
            mainExecutor
        )

        onDispose {
            runCatching { providerRef?.unbindAll() }
            runCatching { mlKitScanner?.close() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize()
    )
}

private fun decodeFrameWithZxing(
    imageProxy: ImageProxy,
    reader: QRCodeReader,
    hints: Map<DecodeHintType, Any>
): String? {
    val w = imageProxy.width
    val h = imageProxy.height
    if (w <= 0 || h <= 0 || imageProxy.planes.isEmpty()) return null

    val plane = imageProxy.planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val yBytes = ByteArray(w * h)

    buf.rewind()
    if (pixelStride == 1 && rowStride == w && buf.remaining() >= w * h) {
        buf.get(yBytes, 0, w * h)
    } else {
        var dst = 0
        val limit = buf.limit()
        for (row in 0 until h) {
            val rowStart = row * rowStride
            for (col in 0 until w) {
                val idx = rowStart + col * pixelStride
                yBytes[dst++] = if (idx < limit) buf.get(idx) else 0
            }
        }
    }

    val source = PlanarYUVLuminanceSource(yBytes, w, h, 0, 0, w, h, false)
    return runCatching {
        reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
    }.also {
        reader.reset()
    }.getOrNull()
}