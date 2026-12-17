package com.vineyard.editoraPRO.app.domain.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Composites the app logo watermark (semi-transparent, bottom-right corner)
 * onto exported still images and video frames when clean export credits are not used.
 */
object WatermarkOverlayHelper {

    // 70% opacity for a clean, non-intrusive semi-transparent watermark
    private val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = (255 * 0.70f).roundToInt()
    }

    @Volatile
    private var cachedRawLogo: Bitmap? = null

    @Volatile
    private var cachedScaledWatermark: Bitmap? = null
    private var cachedWidth: Int = -1
    private var cachedHeight: Int = -1

    /**
     * Draws the watermark directly onto a mutable Bitmap.
     */
    fun drawWatermarkOnBitmap(targetBitmap: Bitmap, context: Context) {
        if (targetBitmap.isRecycled) return
        val canvas = Canvas(targetBitmap)
        drawWatermark(canvas, targetBitmap.width, targetBitmap.height, context)
    }

    /**
     * Draws the watermark onto any active Canvas (used frame-by-frame during MP4 video export).
     */
    fun drawWatermark(canvas: Canvas, canvasWidth: Int, canvasHeight: Int, context: Context) {
        val watermarkBmp = getOrCreateScaledWatermark(canvasWidth, canvasHeight, context) ?: return

        // Position: Extreme bottom-right corner with 4% safe inset margin
        val marginX = (canvasWidth * 0.04f).roundToInt()
        val marginY = (canvasHeight * 0.04f).roundToInt()

        val left = (canvasWidth - watermarkBmp.width - marginX).toFloat()
        val top = (canvasHeight - watermarkBmp.height - marginY).toFloat()

        canvas.drawBitmap(watermarkBmp, left, top, watermarkPaint)
    }

    @Synchronized
    private fun getOrCreateScaledWatermark(targetW: Int, targetH: Int, context: Context): Bitmap? {
        if (cachedScaledWatermark != null && cachedWidth == targetW && cachedHeight == targetH && !cachedScaledWatermark!!.isRecycled) {
            return cachedScaledWatermark
        }

        val raw = getOrCreateRawLogo(context) ?: return null

        // Scale logo to ~9% of canvas width (bounded between 36px and 220px)
        val desiredWidth = (targetW * 0.09f).roundToInt().coerceIn(36, 220)
        val aspectRatio = raw.height.toFloat() / raw.width.toFloat()
        val desiredHeight = max(1, (desiredWidth * aspectRatio).roundToInt())

        val scaled = Bitmap.createScaledBitmap(raw, desiredWidth, desiredHeight, true)
        cachedScaledWatermark = scaled
        cachedWidth = targetW
        cachedHeight = targetH
        return scaled
    }

    @Synchronized
    private fun getOrCreateRawLogo(context: Context): Bitmap? {
        if (cachedRawLogo != null && !cachedRawLogo!!.isRecycled) {
            return cachedRawLogo
        }

        // Resolves @drawable/editorapro cleanly across package variants
        val resId = context.resources.getIdentifier("editorapro", "drawable", context.packageName)
        if (resId != 0) {
            val drawable = ContextCompat.getDrawable(context, resId)
            if (drawable != null) {
                val bmp = drawable.toBitmap()
                cachedRawLogo = bmp
                return bmp
            }
        }
        return null
    }

    /**
     * Clears cached bitmaps on app memory trim or lifecycle destroy.
     */
    fun clearCache() {
        cachedScaledWatermark?.let { if (!it.isRecycled) it.recycle() }
        cachedScaledWatermark = null
        cachedRawLogo?.let { if (!it.isRecycled) it.recycle() }
        cachedRawLogo = null
        cachedWidth = -1
        cachedHeight = -1
    }
}