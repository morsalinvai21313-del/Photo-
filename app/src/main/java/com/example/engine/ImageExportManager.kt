package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.DrawableRes
import com.example.model.EditorSnapshot
import com.example.model.ExportFormat
import com.example.model.ExportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ImageExportManager {

    fun defaultFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "PIXORA_$stamp"
    }

    suspend fun exportFullResolution(
        context: Context,
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        snapshot: EditorSnapshot,
        format: ExportFormat,
        quality: Int,
        rawFileName: String
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val fullSource = ImageLoaderHelper.loadFullResolution(
                context = context,
                uri = sourceUri,
                drawableRes = sourceDrawableRes,
                cachedFilePath = cachedSourceFilePath
            ).getOrThrow()

            var rendered: Bitmap? = null
            try {
                rendered = ImageRenderPipeline.render(
                    source = fullSource,
                    snapshot = snapshot,
                    includeCrop = true,
                    context = context,
                    includeOverlays = true
                )

                val safeBaseName = sanitizeFileName(rawFileName).ifBlank { defaultFileName() }
                val finalFileName = "$safeBaseName.${format.extension}"
                val compressFormat = resolveCompressFormat(format)
                val effectiveQuality = if (format == ExportFormat.PNG) 100 else quality.coerceIn(10, 100)

                val outUri = saveToMediaStoreOrAppPictures(
                    context = context,
                    bitmap = rendered,
                    fileName = finalFileName,
                    mimeType = format.mimeType,
                    compressFormat = compressFormat,
                    quality = effectiveQuality
                )

                ExportResult(
                    fileName = finalFileName,
                    width = rendered.width,
                    height = rendered.height,
                    outputUriString = outUri.toString()
                )
            } finally {
                if (rendered != null && rendered !== fullSource && !rendered.isRecycled) {
                    rendered.recycle()
                }
                if (!fullSource.isRecycled) {
                    fullSource.recycle()
                }
            }
        }
    }

    private fun resolveCompressFormat(format: ExportFormat): Bitmap.CompressFormat = when (format) {
        ExportFormat.PNG -> Bitmap.CompressFormat.PNG
        ExportFormat.JPG -> Bitmap.CompressFormat.JPEG
        ExportFormat.WEBP -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
    }

    private fun saveToMediaStoreOrAppPictures(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
        mimeType: String,
        compressFormat: Bitmap.CompressFormat,
        quality: Int
    ): Uri {
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Pixora")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore could not create output entry")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(compressFormat, quality, out)) {
                        throw IllegalStateException("Bitmap compression failed")
                    }
                } ?: throw IllegalStateException("Unable to open MediaStore output stream")

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val pixoraDir = File(baseDir, "Pixora").apply { if (!exists()) mkdirs() }
            val outFile = File(pixoraDir, fileName)
            FileOutputStream(outFile).use { out ->
                if (!bitmap.compress(compressFormat, quality, out)) {
                    throw IllegalStateException("Bitmap compression failed")
                }
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return Uri.fromFile(outFile)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .removeSuffix(".png")
            .removeSuffix(".jpg")
            .removeSuffix(".jpeg")
            .removeSuffix(".webp")
    }
}
