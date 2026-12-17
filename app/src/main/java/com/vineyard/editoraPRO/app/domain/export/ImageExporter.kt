package com.vineyard.editoraPRO.app.domain.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.vineyard.editoraPRO.app.data.model.ImageExportFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ImageExportResult(
    val file: File,
    val shareUri: Uri,
    val width: Int,
    val height: Int,
    val sizeBytes: Long
)

/**
 * Dedicated hardware/software Still Image Exporter.
 * Encodes the rendered ARGB_8888 Bitmap to the original format (PNG or JPEG),
 * provides FileProvider share URIs, and writes directly to Pictures/editoraPRO
 * via MediaStore without invoking video hardware encoders or MediaMuxer.
 */
class ImageExporter(private val context: Context) {

    private val imageCacheDir: File
        get() = File(context.cacheDir, "images").apply { mkdirs() }

    suspend fun exportImage(
        bitmap: Bitmap,
        format: ImageExportFormat,
        quality: Int = 95,
        includeWatermark: Boolean = false
    ): ImageExportResult = withContext(Dispatchers.IO) {
        val fileName = "editora_render_${System.currentTimeMillis()}.${format.extension}"
        val outFile = File(imageCacheDir, fileName)

        val bitmapToCompress = if (includeWatermark) {
            bitmap.copy(Bitmap.Config.ARGB_8888, true).also { mutableCopy ->
                WatermarkOverlayHelper.drawWatermarkOnBitmap(mutableCopy, context)
            }
        } else {
            bitmap
        }

        try {
            FileOutputStream(outFile).use { fos ->
                val safeQuality = if (format == ImageExportFormat.PNG) 100 else quality.coerceIn(50, 100)
                bitmapToCompress.compress(format.compressFormat, safeQuality, fos)
                fos.flush()
            }
        } finally {
            if (bitmapToCompress !== bitmap && !bitmapToCompress.isRecycled) {
                bitmapToCompress.recycle()
            }
        }

        val shareUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )

        ImageExportResult(
            file = outFile,
            shareUri = shareUri,
            width = bitmap.width,
            height = bitmap.height,
            sizeBytes = outFile.length()
        )
    }

    suspend fun saveToPicturesGallery(
        file: File,
        format: ImageExportFormat,
        displayName: String
    ): Uri? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) return@withContext null

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/editoraPRO")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null

        try {
            resolver.openOutputStream(uri)?.use { outStream ->
                file.inputStream().use { inStream ->
                    inStream.copyTo(outStream)
                }
                outStream.flush()
            } ?: return@withContext null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    suspend fun saveBitmapToPicturesGallery(
        bitmap: Bitmap,
        format: ImageExportFormat,
        displayName: String,
        quality: Int = 100
    ): Uri? = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled) return@withContext null

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/editoraPRO")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null

        try {
            val safeQuality = if (format == ImageExportFormat.PNG) 100 else quality.coerceIn(50, 100)
            resolver.openOutputStream(uri)?.use { outStream ->
                bitmap.compress(format.compressFormat, safeQuality, outStream)
                outStream.flush()
            } ?: return@withContext null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    fun clearCachedImages() {
        runCatching {
            val dir = File(context.cacheDir, "images")
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    runCatching { file.delete() }
                }
            }
        }
    }
}