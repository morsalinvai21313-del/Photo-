package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

data class LoadedImageData(
    val previewBitmap: Bitmap,
    val originalWidth: Int,
    val originalHeight: Int
)

object ImageLoaderHelper {

    private const val PREVIEW_MAX_DIM = 1600

    suspend fun loadPreview(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?
    ): Result<LoadedImageData> = withContext(Dispatchers.IO) {
        runCatching {
            when {
                uri != null -> loadFromUri(context, uri, PREVIEW_MAX_DIM)
                drawableRes != null && drawableRes != 0 ->
                    loadFromDrawable(context, drawableRes, PREVIEW_MAX_DIM)
                else -> throw IllegalArgumentException("No image source specified")
            }
        }
    }

    suspend fun loadFullResolution(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        runCatching {
            when {
                uri != null -> loadFromUri(context, uri, maxDimension = null).previewBitmap
                drawableRes != null && drawableRes != 0 ->
                    loadFromDrawable(context, drawableRes, maxDimension = null).previewBitmap
                else -> throw IllegalArgumentException("No image source specified")
            }
        }
    }

    private fun loadFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int?
    ): LoadedImageData {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw IllegalStateException("Unable to open image stream")

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Unsupported or corrupted image format")
        }

        val exifOrientation = try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val sampleSize = if (maxDimension != null) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }

        var decoded = decodeUriWithRetry(context, uri, sampleSize)
        decoded = applyExifOrientation(decoded, exifOrientation)

        val orientedDims = computeOrientedDimensions(
            bounds.outWidth,
            bounds.outHeight,
            exifOrientation
        )

        val finalBitmap = if (maxDimension != null) {
            scaleDownIfNeeded(decoded, maxDimension)
        } else {
            decoded
        }

        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = orientedDims.first,
            originalHeight = orientedDims.second
        )
    }

    private fun decodeUriWithRetry(context: Context, uri: Uri, initialSampleSize: Int): Bitmap {
        var sample = initialSampleSize.coerceAtLeast(1)
        repeat(3) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (bmp != null) return bmp
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        throw OutOfMemoryError("Image too large to decode safely")
    }

    private fun loadFromDrawable(
        context: Context,
        @DrawableRes drawableRes: Int,
        maxDimension: Int?
    ): LoadedImageData {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, drawableRes, bounds)
        val sampleSize = if (maxDimension != null) {
            computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        } else {
            1
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeResource(context.resources, drawableRes, opts)
            ?: throw IllegalStateException("Failed to decode sample asset")
        val finalBitmap = if (maxDimension != null) scaleDownIfNeeded(decoded, maxDimension) else decoded
        return LoadedImageData(
            previewBitmap = finalBitmap,
            originalWidth = bounds.outWidth.coerceAtLeast(finalBitmap.width),
            originalHeight = bounds.outHeight.coerceAtLeast(finalBitmap.height)
        )
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while (largest / sample > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun computeOrientedDimensions(width: Int, height: Int, orientation: Int): Pair<Int, Int> {
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> height to width
            else -> width to height
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }
}
