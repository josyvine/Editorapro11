package com.vineyard.editoraPRO.app.domain.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.TextPaint
import android.text.TextUtils
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.max
import kotlin.math.min

/**
 * Generates crisp pixel-aligned QR Bitmaps (both thumbnails and branded shareable PNG cards)
 * and decodes QR images imported from the user's gallery using a dual ML Kit + ZXing pipeline.
 */
object QrBitmapCodec {

    fun generateQrThumbnailBitmap(payload: String, sizePx: Int = 360): Bitmap {
        return renderSharpQrMatrix(payload = payload, targetSizePx = sizePx.coerceIn(180, 1400))
    }

    fun generateQrCardBitmap(
        payload: String,
        title: String,
        subtitle: String,
        sizePx: Int = 960
    ): Bitmap {
        val cardW = sizePx.coerceIn(600, 1440)
        val headerH = (cardW * 0.16f).toInt()
        val footerH = (cardW * 0.10f).toInt()
        val qrPadding = (cardW * 0.06f).toInt()
        val qrSize = cardW - (qrPadding * 2)
        val cardH = headerH + qrSize + footerH

        val outBmp = Bitmap.createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        canvas.drawColor(Color.WHITE)

        val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
        }
        canvas.drawRect(0f, 0f, cardW.toFloat(), headerH.toFloat(), headerBgPaint)

        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(34, 211, 238)
        }
        canvas.drawRect(0f, headerH - 4f, cardW.toFloat(), headerH.toFloat(), accentPaint)

        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(34, 211, 238)
            textSize = cardW * 0.026f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("editoraPRO • AI Edit QR Preset", qrPadding.toFloat(), headerH * 0.36f, brandPaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = cardW * 0.036f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val cleanTitle = TextUtils.ellipsize(
            title.ifBlank { "Shared Edit Script" },
            titlePaint,
            (cardW - qrPadding * 2).toFloat(),
            TextUtils.TruncateAt.END
        ).toString()
        canvas.drawText(cleanTitle, qrPadding.toFloat(), headerH * 0.76f, titlePaint)

        val qrBmp = renderSharpQrMatrix(payload = payload, targetSizePx = qrSize)
        canvas.drawBitmap(qrBmp, qrPadding.toFloat(), headerH.toFloat(), null)
        qrBmp.recycle()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.rgb(226, 232, 240)
        }
        canvas.drawRoundRect(
            RectF(qrPadding.toFloat(), headerH + 6f, (cardW - qrPadding).toFloat(), (headerH + qrSize - 6).toFloat()),
            16f,
            16f,
            borderPaint
        )

        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = cardW * 0.024f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val footerText = "${subtitle.ifBlank { "No-API Preset" }}  •  Scan in editoraPRO → No-API Mode"
        canvas.drawText(
            footerText,
            cardW / 2f,
            headerH + qrSize + footerH * 0.56f,
            footerPaint
        )

        return outBmp
    }

    private fun renderSharpQrMatrix(payload: String, targetSizePx: Int): Bitmap {
        val ecLevel = if (payload.length <= 3350) ErrorCorrectionLevel.M else ErrorCorrectionLevel.L
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ecLevel,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints)
        val mW = matrix.width
        val mH = matrix.height

        val bmp = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val moduleSize = min(targetSizePx.toFloat() / mW.toFloat(), targetSizePx.toFloat() / mH.toFloat())
        val drawW = moduleSize * mW
        val drawH = moduleSize * mH
        val offsetX = (targetSizePx - drawW) / 2f
        val offsetY = (targetSizePx - drawH) / 2f

        val blackPaint = Paint().apply {
            color = Color.BLACK
            isAntiAlias = false
            style = Paint.Style.FILL
        }

        for (y in 0 until mH) {
            val top = offsetY + y * moduleSize
            val bottom = offsetY + (y + 1) * moduleSize
            for (x in 0 until mW) {
                if (matrix.get(x, y)) {
                    val left = offsetX + x * moduleSize
                    val right = offsetX + (x + 1) * moduleSize
                    canvas.drawRect(left, top, right, bottom, blackPaint)
                }
            }
        }
        return bmp
    }

    /**
     * Decodes a QR code from a user-selected gallery image Uri.
     * Attempts ML Kit first (best for tilted/camera photos), then falls back to ZXing
     * HybridBinarizer and GlobalHistogramBinarizer (best for dense Version 40 screenshots).
     */
    fun decodeQrFromUri(context: Context, uri: Uri): String? {
        val bitmap = decodeSampledBitmap(context, uri, maxEdge = 1600) ?: return null
        return try {
            decodeWithMlKit(bitmap) ?: decodeWithZxing(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun decodeWithMlKit(bitmap: Bitmap): String? {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        val scanner = BarcodeScanning.getClient(options)
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val barcodes = Tasks.await(scanner.process(image))
            barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { scanner.close() }
        }
    }

    private fun decodeWithZxing(bitmap: Bitmap): String? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val reader = QRCodeReader()
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8"
        )

        val hybrid = runCatching {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        }.getOrNull()
        if (!hybrid.isNullOrBlank()) return hybrid

        reader.reset()
        return runCatching {
            reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text
        }.getOrNull()
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        val largest = max(rawW, rawH)
        while (largest / sampleSize > maxEdge * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }
}