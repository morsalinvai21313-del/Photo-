package com.example.engine

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.ContextCompat
import com.example.model.EditorSnapshot
import com.example.model.StickerOverlayLayer
import com.example.model.TextAlignOption
import com.example.model.TextOverlayLayer
import kotlin.math.min
import kotlin.math.roundToInt

data class OverlayHitBox(
    val layerId: String,
    val bounds: RectF
)

object ImageOverlayRenderer {

    fun drawOverlays(
        context: Context,
        canvas: Canvas,
        imageRect: RectF,
        snapshot: EditorSnapshot
    ): List<OverlayHitBox> {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return emptyList()

        val textMap = snapshot.textLayers.associateBy { it.id }
        val stickerMap = snapshot.stickerLayers.associateBy { it.id }
        val orderedIds = if (snapshot.overlayOrder.isNotEmpty()) {
            snapshot.overlayOrder
        } else {
            stickerMap.keys.toList() + textMap.keys.toList()
        }

        val hitBoxes = mutableListOf<OverlayHitBox>()
        orderedIds.forEach { layerId ->
            val sticker = stickerMap[layerId]
            if (sticker != null && sticker.isVisible) {
                val box = drawStickerLayer(context, canvas, imageRect, sticker)
                hitBoxes.add(OverlayHitBox(sticker.id, box))
            }
            val text = textMap[layerId]
            if (text != null && text.isVisible && text.text.isNotBlank()) {
                val box = drawTextLayer(canvas, imageRect, text)
                hitBoxes.add(OverlayHitBox(text.id, box))
            }
        }
        return hitBoxes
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
        val side = (layer.scale * shortSide).coerceAtLeast(16f)
        val half = side / 2f

        val drawable = ContextCompat.getDrawable(context, layer.drawableRes)
        if (drawable != null) {
            canvas.save()
            canvas.rotate(layer.rotationDegrees, cx, cy)
            drawable.setBounds(
                (cx - half).roundToInt(),
                (cy - half).roundToInt(),
                (cx + half).roundToInt(),
                (cy + half).roundToInt()
            )
            drawable.draw(canvas)
            canvas.restore()
        }

        return RectF(cx - half, cy - half, cx + half, cy + half)
    }

    private fun drawTextLayer(
        canvas: Canvas,
        imageRect: RectF,
        layer: TextOverlayLayer
    ): RectF {
        val shortSide = min(imageRect.width(), imageRect.height())
        val pixelSize = ((layer.fontSizeSp / 360f) * shortSide).coerceAtLeast(10f)

        val style = when {
            layer.isBold && layer.isItalic -> Typeface.BOLD_ITALIC
            layer.isBold -> Typeface.BOLD
            layer.isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = layer.colorInt
            textSize = pixelSize
            typeface = Typeface.create(Typeface.SANS_SERIF, style)
            setShadowLayer(
                pixelSize * 0.10f,
                0f,
                pixelSize * 0.05f,
                if (Color.luminance(layer.colorInt) > 0.4f) 0xAA000000.toInt() else 0x88FFFFFF.toInt()
            )
        }

        val maxTextWidth = (imageRect.width() * 0.88f).roundToInt().coerceAtLeast(48)
        val layoutAlign = when (layer.alignment) {
            TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }

        val lines = layer.text.split("\n")
        val measuredMaxLine = lines.maxOfOrNull { textPaint.measureText(it) } ?: 0f
        val layoutWidth = (measuredMaxLine + pixelSize * 0.6f).roundToInt().coerceIn(48, maxTextWidth)

        val staticLayout = StaticLayout.Builder
            .obtain(layer.text, 0, layer.text.length, textPaint, layoutWidth)
            .setAlignment(layoutAlign)
            .setIncludePad(false)
            .build()

        val cx = imageRect.left + layer.x * imageRect.width()
        val cy = imageRect.top + layer.y * imageRect.height()
        val drawLeft = cx - staticLayout.width / 2f
        val drawTop = cy - staticLayout.height / 2f

        canvas.save()
        canvas.translate(drawLeft, drawTop)
        staticLayout.draw(canvas)
        canvas.restore()

        val pad = pixelSize * 0.25f
        return RectF(
            drawLeft - pad,
            drawTop - pad,
            drawLeft + staticLayout.width + pad,
            drawTop + staticLayout.height + pad
        )
    }
}
