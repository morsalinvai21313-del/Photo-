package com.example.ui.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

class EditorCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var bitmap: Bitmap? = null
    private var originalWidth: Int = 0
    private var originalHeight: Int = 0

    private val drawMatrix = Matrix()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var fitScale = 1f
    private var currentZoomFactor = 1f // 1f = Fit-to-Screen
    private var panX = 0f
    private var panY = 0f

    var gesturesEnabled: Boolean = true
    var onZoomChanged: ((zoomPercent: Int, isFit: Boolean) -> Unit)? = null
    var onImageBoundsUpdated: ((RectF) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                val prevFactor = currentZoomFactor
                val nextFactor = (currentZoomFactor * detector.scaleFactor).coerceIn(0.9f, 6.0f)
                val ratio = nextFactor / prevFactor
                val cx = width / 2f
                val cy = height / 2f
                panX = (panX - (detector.focusX - cx)) * ratio + (detector.focusX - cx)
                panY = (panY - (detector.focusY - cy)) * ratio + (detector.focusY - cy)
                currentZoomFactor = nextFactor
                clampPan()
                invalidate()
                notifyZoom()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                panX -= distanceX
                panY -= distanceY
                clampPan()
                invalidate()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!gesturesEnabled || bitmap == null) return false
                if (abs(currentZoomFactor - 1f) < 0.08f) {
                    val target = 2.4f
                    val cx = width / 2f
                    val cy = height / 2f
                    panX = -(e.x - cx) * (target - 1f)
                    panY = -(e.y - cy) * (target - 1f)
                    currentZoomFactor = target
                } else {
                    currentZoomFactor = 1f
                    panX = 0f
                    panY = 0f
                }
                clampPan()
                invalidate()
                notifyZoom()
                onImageBoundsUpdated?.invoke(getImageDisplayRect())
                return true
            }
        }
    )

    fun setBitmap(newBitmap: Bitmap?, origW: Int = 0, origH: Int = 0, resetTransform: Boolean = false) {
        val sizeChanged = bitmap == null ||
            newBitmap == null ||
            bitmap?.width != newBitmap.width ||
            bitmap?.height != newBitmap.height
        bitmap = newBitmap
        if (origW > 0 && origH > 0) {
            originalWidth = origW
            originalHeight = origH
        }
        if (resetTransform || sizeChanged) {
            recomputeFitScale()
            currentZoomFactor = 1f
            panX = 0f
            panY = 0f
            notifyZoom()
        }
        invalidate()
        post { onImageBoundsUpdated?.invoke(getImageDisplayRect()) }
    }

    fun fitToScreen() {
        recomputeFitScale()
        currentZoomFactor = 1f
        panX = 0f
        panY = 0f
        invalidate()
        notifyZoom()
        onImageBoundsUpdated?.invoke(getImageDisplayRect())
    }

    fun toggleFitOrOriginalZoom() {
        val bmp = bitmap ?: return
        if (abs(currentZoomFactor - 1f) > 0.08f) {
            fitToScreen()
        } else {
            val targetOrigW = if (originalWidth > 0) originalWidth else bmp.width
            val scaleFor100 = (targetOrigW.toFloat() / bmp.width.toFloat()) / fitScale.coerceAtLeast(0.01f)
            currentZoomFactor = scaleFor100.coerceIn(1.25f, 5.0f)
            panX = 0f
            panY = 0f
            clampPan()
            invalidate()
            notifyZoom()
            onImageBoundsUpdated?.invoke(getImageDisplayRect())
        }
    }

    fun getImageDisplayRect(): RectF {
        val bmp = bitmap ?: return RectF()
        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val left = (width - dispW) / 2f + panX
        val top = (height - dispH) / 2f + panY
        return RectF(left, top, left + dispW, top + dispH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeFitScale()
        clampPan()
        notifyZoom()
        post { onImageBoundsUpdated?.invoke(getImageDisplayRect()) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!gesturesEnabled || bitmap == null) return false
        val scaleHandled = scaleDetector.onTouchEvent(event)
        val gestureHandled = gestureDetector.onTouchEvent(event)
        return scaleHandled || gestureHandled || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled) return

        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val left = (width - dispW) / 2f + panX
        val top = (height - dispH) / 2f + panY

        drawMatrix.reset()
        drawMatrix.postScale(totalScale, totalScale)
        drawMatrix.postTranslate(left, top)
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
    }

    private fun recomputeFitScale() {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) return
        val padding = resources.displayMetrics.density * 16f
        val availW = (width - padding).coerceAtLeast(1f)
        val availH = (height - padding).coerceAtLeast(1f)
        fitScale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
    }

    private fun clampPan() {
        val bmp = bitmap ?: return
        val totalScale = fitScale * currentZoomFactor
        val dispW = bmp.width * totalScale
        val dispH = bmp.height * totalScale
        val maxPanX = ((dispW - width) / 2f).coerceAtLeast(0f)
        val maxPanY = ((dispH - height) / 2f).coerceAtLeast(0f)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun notifyZoom() {
        val isFit = abs(currentZoomFactor - 1f) < 0.05f
        val percent = (currentZoomFactor * 100f).roundToInt().coerceAtLeast(10)
        onZoomChanged?.invoke(percent, isFit)
    }
}
