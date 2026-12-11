package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.example.model.EditorSnapshot
import com.example.model.ImageOverlayLayer
import com.example.model.MergedOverlayLayer
import com.example.model.StickerOverlayLayer
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class OverlayHitBox(
    val layerId: String,
    val bounds: RectF
)

object ImageOverlayRenderer {

    private val bitmapLayerCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        bitmapLayerCache.evictAll()
    }

    fun drawOverlays(
        context: Context,
        canvas: Canvas,
        imageRect: RectF,
        snapshot: EditorSnapshot,
        usePreviewCache: Boolean = true
    ): List<OverlayHitBox> {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return emptyList()

        val textMap = snapshot.textLayers.associateBy { it.id }
        val shapeMap = snapshot.shapeLayers.associateBy { it.id }
        val stickerMap = snapshot.stickerLayers.associateBy { it.id }
        val imageMap = snapshot.imageOverlays.associateBy { it.id }
        val mergedMap = snapshot.mergedLayers.associateBy { it.id }
        val orderedIds = snapshot.effectiveOverlayOrder()

        val hitBoxes = mutableListOf<OverlayHitBox>()
        orderedIds.forEach { layerId ->
            if (!snapshot.isOverlayVisibleInHierarchy(layerId)) return@forEach
            val groupOpacity = snapshot.getOverlayParentGroupId(layerId)
                ?.let { snapshot.findGroup(it)?.opacity } ?: 1f

            val merged = mergedMap[layerId]
            if (merged != null) {
                val eff = if (groupOpacity < 0.999f) merged.copy(opacity = merged.opacity * groupOpacity) else merged
                val box = drawMergedLayer(canvas, imageRect, eff)
                if (!box.isEmpty) hitBoxes.add(OverlayHitBox(merged.id, box))
            }

            val imgLayer = imageMap[layerId]
            if (imgLayer != null) {
                val eff = if (groupOpacity < 0.999f) imgLayer.copy(opacity = imgLayer.opacity * groupOpacity) else imgLayer
                val box = drawImageOverlayLayer(canvas, imageRect, eff)
                if (!box.isEmpty) hitBoxes.add(OverlayHitBox(imgLayer.id, box))
            }

            val shape = shapeMap[layerId]
            if (shape != null) {
                val eff = if (groupOpacity < 0.999f) shape.copy(opacity = shape.opacity * groupOpacity) else shape
                val box = ShapeRenderer.drawShapeLayer(canvas, imageRect, eff, usePreviewCache)
                if (!box.isEmpty) hitBoxes.add(OverlayHitBox(shape.id, box))
            }

            val sticker = stickerMap[layerId]
            if (sticker != null) {
                val eff = if (groupOpacity < 0.999f) sticker.copy(opacity = sticker.opacity * groupOpacity) else sticker
                val box = drawStickerLayer(context, canvas, imageRect, eff)
                if (!box.isEmpty) hitBoxes.add(OverlayHitBox(sticker.id, box))
            }

            val text = textMap[layerId]
            if (text != null && text.text.isNotBlank()) {
                val eff = if (groupOpacity < 0.999f) text.copy(opacity = text.opacity * groupOpacity) else text
                val box = TextEffectRenderer.drawTextLayer(context, canvas, imageRect, eff, usePreviewCache)
                if (!box.isEmpty) hitBoxes.add(OverlayHitBox(text.id, box))
            }
        }
        return hitBoxes
    }

    fun computeGroupUnionBox(snapshot: EditorSnapshot, groupId: String, hitBoxes: List<OverlayHitBox>): RectF? {
        val childIds = snapshot.getGroupChildIds(groupId).toSet()
        if (childIds.isEmpty()) return null
        val union = RectF()
        hitBoxes.forEach { box ->
            if (box.layerId in childIds && !box.bounds.isEmpty) {
                union.union(box.bounds)
            }
        }
        return if (union.isEmpty) null else union
    }

    fun renderSingleLayerToBitmap(
        context: Context,
        snapshot: EditorSnapshot,
        layerId: String,
        canvasShortSide: Int = 1080
    ): Bitmap? {
        val targetIds = if (snapshot.findGroup(layerId) != null) {
            snapshot.getGroupChildIds(layerId).toSet()
        } else {
            setOf(layerId)
        }
        if (targetIds.isEmpty()) return null

        val isolatedSnapshot = snapshot.copy(
            textLayers = snapshot.textLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            shapeLayers = snapshot.shapeLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            stickerLayers = snapshot.stickerLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            imageOverlays = snapshot.imageOverlays.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            mergedLayers = snapshot.mergedLayers.filter { it.id in targetIds }.map { it.copy(isVisible = true, parentGroupId = null) },
            groups = emptyList(),
            overlayOrder = snapshot.effectiveOverlayOrder().filter { it in targetIds }
        )

        val side = canvasShortSide.coerceIn(512, 2048)
        val bmp = runCatching { Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(bmp)
        val boxes = drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, side.toFloat(), side.toFloat()),
            snapshot = isolatedSnapshot,
            usePreviewCache = false
        )

        val union = RectF()
        boxes.forEach { if (!it.bounds.isEmpty) union.union(it.bounds) }
        if (union.isEmpty) {
            bmp.recycle()
            return null
        }

        val pad = side * 0.06f
        union.inset(-pad, -pad)
        union.intersect(0f, 0f, side.toFloat(), side.toFloat())
        val cx = union.left.roundToInt().coerceIn(0, side - 2)
        val cy = union.top.roundToInt().coerceIn(0, side - 2)
        val cw = union.width().roundToInt().coerceIn(2, side - cx)
        val ch = union.height().roundToInt().coerceIn(2, side - cy)

        val cropped = Bitmap.createBitmap(bmp, cx, cy, cw, ch)
        if (cropped !== bmp) bmp.recycle()
        return cropped
    }

    fun bakeVisibleOverlaysToFile(
        context: Context,
        snapshot: EditorSnapshot,
        outputWidth: Int,
        outputHeight: Int
    ): MergedOverlayLayer? {
        val visibleIds = snapshot.effectiveOverlayOrder()
            .filter { snapshot.isOverlayVisibleInHierarchy(it) }
            .toSet()
        if (visibleIds.isEmpty()) return null

        val w = outputWidth.coerceIn(128, 2048)
        val h = outputHeight.coerceIn(128, 2048)
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(bmp)
        val boxes = drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = RectF(0f, 0f, w.toFloat(), h.toFloat()),
            snapshot = snapshot,
            usePreviewCache = false
        )
        val pad = max(w, h) * 0.05f
        val union = RectF()
        boxes.forEach { if (!it.bounds.isEmpty) union.union(it.bounds) }
        if (union.isEmpty) {
            union.set(0f, 0f, w.toFloat(), h.toFloat())
        } else {
            union.inset(-pad, -pad)
            union.intersect(0f, 0f, w.toFloat(), h.toFloat())
        }
        val cropX = union.left.roundToInt().coerceIn(0, w - 2)
        val cropY = union.top.roundToInt().coerceIn(0, h - 2)
        val cropW = union.width().roundToInt().coerceIn(2, w - cropX)
        val cropH = union.height().roundToInt().coerceIn(2, h - cropY)
        val cropped = Bitmap.createBitmap(bmp, cropX, cropY, cropW, cropH)
        bmp.recycle()

        val dir = File(context.cacheDir, "merged_layers").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "merged_${UUID.randomUUID()}.png")
        FileOutputStream(outFile).use { out ->
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        cropped.recycle()

        val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
        return MergedOverlayLayer(
            id = "merged_${UUID.randomUUID()}",
            customName = "Merged Overlay",
            bakedPngPath = outFile.absolutePath,
            x = ((cropX + cropW * 0.5f) / w.toFloat()).coerceIn(0.05f, 0.95f),
            y = ((cropY + cropH * 0.5f) / h.toFloat()).coerceIn(0.05f, 0.95f),
            widthRatio = (cropW / shortSide).coerceIn(0.08f, 1.5f),
            heightRatio = (cropH / shortSide).coerceIn(0.08f, 1.5f)
        )
    }

    private fun drawMergedLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: MergedOverlayLayer
    ): RectF {
        val cached = decodeCachedBitmap(layer.bakedPngPath) ?: return RectF()
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = (layer.widthRatio * shortSide).coerceAtLeast(16f)
        val drawH = (layer.heightRatio * shortSide).coerceAtLeast(16f)
        val dst = RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        canvas.save()
        canvas.rotate(layer.rotationDegrees, cx, cy)
        canvas.drawBitmap(cached, null, dst, paint)
        canvas.restore()
        return dst
    }

    private fun drawImageOverlayLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: ImageOverlayLayer
    ): RectF {
        val cached = decodeCachedBitmap(layer.cachedImagePath) ?: return RectF()
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = (layer.widthRatio * shortSide).coerceAtLeast(16f)
        val drawH = (layer.heightRatio * shortSide).coerceAtLeast(16f)
        val dst = RectF(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        canvas.save()
        canvas.rotate(layer.rotationDegrees, cx, cy)
        canvas.drawBitmap(cached, null, dst, paint)
        canvas.restore()
        return dst
    }

    private fun decodeCachedBitmap(path: String): Bitmap? {
        if (path.isBlank()) return null
        bitmapLayerCache.get(path)?.takeIf { !it.isRecycled }?.let { return it }
        val file = File(path)
        if (!file.exists()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > 1600) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()?.also {
            bitmapLayerCache.put(path, it)
        }
    }

    private fun drawStickerLayer(
        context: Context,
        canvas: Canvas,
        imageRect: RectF,
        layer: StickerOverlayLayer
    ): RectF {
        val shortSide = min(imageRect.width(), imageRect.height())
        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawW = ((if (layer.widthRatio > 0.01f) layer.widthRatio else layer.scale) * shortSide).coerceAtLeast(16f)
        val drawH = ((if (layer.heightRatio > 0.01f) layer.heightRatio else layer.scale) * shortSide).coerceAtLeast(16f)
        val halfW = drawW / 2f
        val halfH = drawH / 2f

        val drawable = ContextCompat.getDrawable(context, layer.drawableRes)?.mutate()
        if (drawable != null) {
            drawable.alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
            canvas.save()
            canvas.rotate(layer.rotationDegrees, cx, cy)
            drawable.setBounds(
                (cx - halfW).roundToInt(),
                (cy - halfH).roundToInt(),
                (cx + halfW).roundToInt(),
                (cy + halfH).roundToInt()
            )
            drawable.draw(canvas)
            canvas.restore()
        }

        return RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }
}
