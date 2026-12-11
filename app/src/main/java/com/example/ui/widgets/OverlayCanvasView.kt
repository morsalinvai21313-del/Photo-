package com.example.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.ImageOverlayRenderer
import com.example.engine.OverlayHitBox
import com.example.model.EditorSnapshot

class OverlayCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val touchSlopPx = 14f * density

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private var imageRect = RectF()
    private var snapshot = EditorSnapshot()
    private var selectedLayerId: String? = null
    private var showSelectionOutline: Boolean = false
    private var hitBoxes: List<OverlayHitBox> = emptyList()

    private var draggingLayerId: String? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    var onLayerSelected: ((String) -> Unit)? = null
    var onLayerMoved: ((layerId: String, normX: Float, normY: Float) -> Unit)? = null
    var onLayerDragFinished: (() -> Unit)? = null

    fun setState(
        bounds: RectF,
        newSnapshot: EditorSnapshot,
        selectedId: String?,
        showSelection: Boolean
    ) {
        imageRect.set(bounds)
        snapshot = newSnapshot
        selectedLayerId = selectedId
        showSelectionOutline = showSelection
        invalidate()
    }

    fun updateImageBounds(bounds: RectF) {
        imageRect.set(bounds)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return
        hitBoxes = ImageOverlayRenderer.drawOverlays(context, canvas, imageRect, snapshot)

        if (showSelectionOutline && selectedLayerId != null) {
            val activeBox = hitBoxes.firstOrNull { it.layerId == selectedLayerId }?.bounds
            if (activeBox != null) {
                canvas.drawRoundRect(activeBox, 6f * density, 6f * density, selectionPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitBoxes.asReversed().firstOrNull { box ->
                    val expanded = RectF(
                        box.bounds.left - touchSlopPx,
                        box.bounds.top - touchSlopPx,
                        box.bounds.right + touchSlopPx,
                        box.bounds.bottom + touchSlopPx
                    )
                    expanded.contains(event.x, event.y)
                } ?: return false

                draggingLayerId = hit.layerId
                lastTouchX = event.x
                lastTouchY = event.y
                onLayerSelected?.invoke(hit.layerId)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val id = draggingLayerId ?: return false
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y

                val normDx = dx / imageRect.width()
                val normDy = dy / imageRect.height()

                val text = snapshot.findTextLayer(id)
                if (text != null) {
                    val nx = (text.x + normDx).coerceIn(0.04f, 0.96f)
                    val ny = (text.y + normDy).coerceIn(0.04f, 0.96f)
                    onLayerMoved?.invoke(id, nx, ny)
                    return true
                }

                val sticker = snapshot.findStickerLayer(id)
                if (sticker != null) {
                    val nx = (sticker.x + normDx).coerceIn(0.04f, 0.96f)
                    val ny = (sticker.y + normDy).coerceIn(0.04f, 0.96f)
                    onLayerMoved?.invoke(id, nx, ny)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingLayerId != null) {
                    draggingLayerId = null
                    onLayerDragFinished?.invoke()
                    return true
                }
            }
        }
        return false
    }
}
