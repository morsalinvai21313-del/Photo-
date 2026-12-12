package com.example.ui.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.MaskRenderer
import com.example.model.EffectMaskConfig
import com.example.model.MaskGradientMode
import com.example.model.MaskPoint
import com.example.model.MaskStroke
import com.example.model.MaskToolMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MaskCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private var imageBounds = RectF()
    private var isMaskPaintingMode = false
    private var isCenterPositionMode = false

    private var maskConfig = EffectMaskConfig()
    private var maskToolMode = MaskToolMode.BRUSH
    private var brushSizeRatio = 0.08f
    private var brushHardness = 0.65f
    private var brushFlow = 0.85f

    private var fxCenterX = 0.5f
    private var fxCenterY = 0.5f

    private var activeStrokePoints = mutableListOf<MaskPoint>()
    private var lastTouchPxX = -1f
    private var lastTouchPxY = -1f
    private var isPointerDown = false
    private var gradStartNorm = MaskPoint(0.2f, 0.2f)
    private var gradEndNorm = MaskPoint(0.8f, 0.8f)

    private var maskPreviewBitmap: Bitmap? = null
    private var lastMaskHash = 0

    var onStrokeCommitted: ((MaskStroke) -> Unit)? = null
    var onGradientUpdated: ((MaskGradientMode, Float, Float, Float, Float, Boolean) -> Unit)? = null
    var onCenterPositionChanged: ((Float, Float, Boolean) -> Unit)? = null

    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val brushPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val liveStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAFF525A.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val gradientGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private val focalRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }

    private val focalFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.FILL
    }

    fun updateImageBounds(bounds: RectF) {
        if (imageBounds != bounds) {
            imageBounds.set(bounds)
            rebuildMaskPreviewBitmap(force = true)
            invalidate()
        }
    }

    fun setMaskState(
        bounds: RectF,
        maskMode: Boolean,
        centerMode: Boolean,
        config: EffectMaskConfig,
        toolMode: MaskToolMode,
        sizeRatio: Float,
        hardness: Float,
        flow: Float,
        centerX: Float,
        centerY: Float
    ) {
        val boundsChanged = imageBounds != bounds
        imageBounds.set(bounds)
        isMaskPaintingMode = maskMode
        isCenterPositionMode = centerMode && !maskMode
        maskConfig = config
        maskToolMode = toolMode
        brushSizeRatio = sizeRatio
        brushHardness = hardness
        brushFlow = flow
        fxCenterX = centerX
        fxCenterY = centerY

        if (maskMode) {
            rebuildMaskPreviewBitmap(force = boundsChanged)
        } else {
            recyclePreview()
        }
        invalidate()
    }

    private fun rebuildMaskPreviewBitmap(force: Boolean) {
        if (!isMaskPaintingMode || imageBounds.width() < 8f || imageBounds.height() < 8f) {
            recyclePreview()
            return
        }
        val hash = maskConfig.hashCode()
        if (!force && hash == lastMaskHash && maskPreviewBitmap != null) return
        lastMaskHash = hash

        val scale = min(1f, 360f / max(imageBounds.width(), imageBounds.height()))
        val pw = (imageBounds.width() * scale).roundToInt().coerceIn(32, 360)
        val ph = (imageBounds.height() * scale).roundToInt().coerceIn(32, 360)

        recyclePreview()
        maskPreviewBitmap = MaskRenderer.renderMaskOverlayPreview(pw, ph, maskConfig)
    }

    private fun recyclePreview() {
        maskPreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        maskPreviewBitmap = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageBounds.isEmpty) return

        if (isMaskPaintingMode) {
            maskPreviewBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                canvas.drawBitmap(bmp, null, imageBounds, previewPaint)
            }

            if (activeStrokePoints.isNotEmpty() && (maskToolMode == MaskToolMode.BRUSH || maskToolMode == MaskToolMode.ERASER)) {
                val shortSide = min(imageBounds.width(), imageBounds.height())
                liveStrokePaint.strokeWidth = max(4f, brushSizeRatio * shortSide * 2f)
                liveStrokePaint.color = if (maskToolMode == MaskToolMode.ERASER) 0x9938BDF8.toInt() else 0xAAFF525A.toInt()
                val path = Path()
                activeStrokePoints.forEachIndexed { idx, pt ->
                    val px = imageBounds.left + pt.x * imageBounds.width()
                    val py = imageBounds.top + pt.y * imageBounds.height()
                    if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                canvas.drawPath(path, liveStrokePaint)
            }

            if (isPointerDown && lastTouchPxX >= 0f && (maskToolMode == MaskToolMode.BRUSH || maskToolMode == MaskToolMode.ERASER)) {
                val r = max(4f, brushSizeRatio * min(imageBounds.width(), imageBounds.height()))
                canvas.drawCircle(lastTouchPxX, lastTouchPxY, r, brushPreviewPaint)
            }

            if (maskConfig.gradientMode != MaskGradientMode.NONE || (isPointerDown && (maskToolMode == MaskToolMode.LINEAR_GRADIENT || maskToolMode == MaskToolMode.RADIAL_GRADIENT))) {
                val sPt = if (isPointerDown) gradStartNorm else MaskPoint(maskConfig.gradStartX, maskConfig.gradStartY)
                val ePt = if (isPointerDown) gradEndNorm else MaskPoint(maskConfig.gradEndX, maskConfig.gradEndY)
                val sx = imageBounds.left + sPt.x * imageBounds.width()
                val sy = imageBounds.top + sPt.y * imageBounds.height()
                val ex = imageBounds.left + ePt.x * imageBounds.width()
                val ey = imageBounds.top + ePt.y * imageBounds.height()
                canvas.drawLine(sx, sy, ex, ey, gradientGuidePaint)
                if (maskConfig.gradientMode == MaskGradientMode.RADIAL || maskToolMode == MaskToolMode.RADIAL_GRADIENT) {
                    val r = hypot((ex - sx).toDouble(), (ey - sy).toDouble()).toFloat().coerceAtLeast(8f)
                    canvas.drawCircle(sx, sy, r, gradientGuidePaint)
                }
                canvas.drawCircle(sx, sy, 7f * density, focalFillPaint)
                canvas.drawCircle(sx, sy, 7f * density, focalRingPaint)
                canvas.drawCircle(ex, ey, 6f * density, focalRingPaint)
            }
        } else if (isCenterPositionMode) {
            val cx = imageBounds.left + fxCenterX.coerceIn(0f, 1f) * imageBounds.width()
            val cy = imageBounds.top + fxCenterY.coerceIn(0f, 1f) * imageBounds.height()
            val r = 13f * density
            canvas.drawCircle(cx, cy, r, focalRingPaint)
            canvas.drawCircle(cx, cy, 4.5f * density, focalFillPaint)
            canvas.drawLine(cx - r * 1.4f, cy, cx - r * 0.45f, cy, focalRingPaint)
            canvas.drawLine(cx + r * 0.45f, cy, cx + r * 1.4f, cy, focalRingPaint)
            canvas.drawLine(cx, cy - r * 1.4f, cx, cy - r * 0.45f, focalRingPaint)
            canvas.drawLine(cx, cy + r * 0.45f, cx, cy + r * 1.4f, focalRingPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if ((!isMaskPaintingMode && !isCenterPositionMode) || imageBounds.isEmpty) {
            return false
        }

        val x = event.x
        val y = event.y
        val normX = ((x - imageBounds.left) / imageBounds.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val normY = ((y - imageBounds.top) / imageBounds.height().coerceAtLeast(1f)).coerceIn(0f, 1f)

        if (!isMaskPaintingMode && isCenterPositionMode) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!imageBounds.contains(x, y)) return false
                    isPointerDown = true
                    fxCenterX = normX
                    fxCenterY = normY
                    onCenterPositionChanged?.invoke(normX, normY, false)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isPointerDown) return false
                    fxCenterX = normX
                    fxCenterY = normY
                    onCenterPositionChanged?.invoke(normX, normY, false)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isPointerDown) return false
                    isPointerDown = false
                    fxCenterX = normX
                    fxCenterY = normY
                    onCenterPositionChanged?.invoke(normX, normY, true)
                    invalidate()
                    return true
                }
            }
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPointerDown = true
                lastTouchPxX = x
                lastTouchPxY = y
                when (maskToolMode) {
                    MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                        activeStrokePoints.clear()
                        activeStrokePoints.add(MaskPoint(normX, normY))
                    }
                    MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                        gradStartNorm = MaskPoint(normX, normY)
                        gradEndNorm = MaskPoint(normX, normY)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointerDown) return false
                lastTouchPxX = x
                lastTouchPxY = y
                when (maskToolMode) {
                    MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                        val last = activeStrokePoints.lastOrNull()
                        if (last == null || hypot((normX - last.x).toDouble(), (normY - last.y).toDouble()) > 0.008) {
                            activeStrokePoints.add(MaskPoint(normX, normY))
                        }
                    }
                    MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                        gradEndNorm = MaskPoint(normX, normY)
                        val gMode = if (maskToolMode == MaskToolMode.LINEAR_GRADIENT) {
                            MaskGradientMode.LINEAR
                        } else {
                            MaskGradientMode.RADIAL
                        }
                        onGradientUpdated?.invoke(gMode, gradStartNorm.x, gradStartNorm.y, gradEndNorm.x, gradEndNorm.y, false)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isPointerDown) return false
                isPointerDown = false
                lastTouchPxX = -1f
                lastTouchPxY = -1f
                when (maskToolMode) {
                    MaskToolMode.BRUSH, MaskToolMode.ERASER -> {
                        if (activeStrokePoints.isNotEmpty()) {
                            onStrokeCommitted?.invoke(
                                MaskStroke(
                                    points = activeStrokePoints.toList(),
                                    isEraser = maskToolMode == MaskToolMode.ERASER,
                                    brushSizeRatio = brushSizeRatio,
                                    hardness = brushHardness,
                                    flow = brushFlow
                                )
                            )
                            activeStrokePoints.clear()
                        }
                    }
                    MaskToolMode.LINEAR_GRADIENT, MaskToolMode.RADIAL_GRADIENT -> {
                        gradEndNorm = MaskPoint(normX, normY)
                        val gMode = if (maskToolMode == MaskToolMode.LINEAR_GRADIENT) {
                            MaskGradientMode.LINEAR
                        } else {
                            MaskGradientMode.RADIAL
                        }
                        onGradientUpdated?.invoke(gMode, gradStartNorm.x, gradStartNorm.y, gradEndNorm.x, gradEndNorm.y, true)
                    }
                }
                invalidate()
                return true
            }
        }
        return false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recyclePreview()
    }
}
