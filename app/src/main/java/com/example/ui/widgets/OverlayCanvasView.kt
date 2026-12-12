package com.example.ui.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.ImageOverlayRenderer
import com.example.engine.ObjectAlignmentManager
import com.example.engine.ObjectTransformManager
import com.example.engine.OverlayHitBox
import com.example.model.EditorSnapshot
import com.example.model.LayerBlendMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

class OverlayCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class DragHandle {
        NONE,
        MOVE,
        CORNER_TL,
        CORNER_TR,
        CORNER_BL,
        CORNER_BR,
        ROTATE
    }

    private val density = resources.displayMetrics.density
    private val touchSlopPx = 14f * density
    private val handleHitRadiusPx = 26f * density
    private val rotateHandleOffsetPx = 28f * density

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private val lockedSelectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFB74D.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.FILL
    }

    private val rotateFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val rotateStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_coral)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xD9121216.toInt()
        style = Paint.Style.FILL
    }

    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    private val loupeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val loupeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    private var imageRect = RectF()
    private var snapshot = EditorSnapshot()
    private var selectedLayerId: String? = null
    private var showSelectionOutline: Boolean = false
    private var hitBoxes: List<OverlayHitBox> = emptyList()

    private var eyedropperActive: Boolean = false
    private var sampleSourceBitmap: Bitmap? = null
    private var eyedropperTouchX: Float = -1f
    private var eyedropperTouchY: Float = -1f
    private var sampledPreviewColor: Int = Color.WHITE

    private var activeLayerId: String? = null
    private var activeDragHandle: DragHandle = DragHandle.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var handlePrevDx = 0f
    private var handlePrevDy = 0f
    private var isMultiTouchGesture = false
    private var prevSpan = 0f
    private var prevAngleDeg = 0f
    private var activeGuideNormX: Float? = null
    private var activeGuideNormY: Float? = null
    private var lockNotifiedThisGesture = false

    var onLayerSelected: ((String) -> Unit)? = null
    var onLayerMoved: ((layerId: String, normX: Float, normY: Float) -> Unit)? = null
    var onLayerTransformGesture: ((layerId: String, scaleFactor: Float, deltaRotationDeg: Float) -> Unit)? = null
    var onLayerResized: ((layerId: String, factorX: Float, factorY: Float) -> Unit)? = null
    var onLayerRotated: ((layerId: String, angleDegrees: Float) -> Unit)? = null
    var onLayerDragFinished: (() -> Unit)? = null
    var onLockedLayerTouched: ((String) -> Unit)? = null
    var onColorSampled: ((colorInt: Int, commit: Boolean) -> Unit)? = null

    fun setState(
        bounds: RectF,
        newSnapshot: EditorSnapshot,
        selectedId: String?,
        showSelection: Boolean,
        isEyedropper: Boolean = false,
        bitmapForSampling: Bitmap? = null
    ) {
        imageRect.set(bounds)
        snapshot = newSnapshot
        selectedLayerId = selectedId
        showSelectionOutline = showSelection
        eyedropperActive = isEyedropper
        sampleSourceBitmap = bitmapForSampling
        if (!isEyedropper) {
            eyedropperTouchX = -1f
            eyedropperTouchY = -1f
        }
        invalidate()
    }

    fun updateImageBounds(bounds: RectF) {
        imageRect.set(bounds)
        invalidate()
    }

    private fun resolveSelectionBounds(targetId: String?): RectF? {
        if (targetId == null) return null
        if (snapshot.findGroup(targetId) != null) {
            return ImageOverlayRenderer.computeGroupUnionBox(snapshot, targetId, hitBoxes)
        }
        return hitBoxes.firstOrNull { it.layerId == targetId }?.bounds
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return

        val hasBlendedOverlay = snapshot.effectiveOverlayOrder().any { id ->
            snapshot.isOverlayVisibleInHierarchy(id) &&
                snapshot.getLayerBlendMode(id) != LayerBlendMode.NORMAL
        }
        if (hasBlendedOverlay) {
            sampleSourceBitmap?.takeIf { !it.isRecycled }?.let { backdrop ->
                canvas.drawBitmap(backdrop, null, imageRect, null)
            }
        }

        hitBoxes = ImageOverlayRenderer.drawOverlays(
            context = context,
            canvas = canvas,
            imageRect = imageRect,
            snapshot = snapshot,
            usePreviewCache = true
        )

        // Smart Snapping Guides
        activeGuideNormX?.let { gx ->
            val xPx = imageRect.left + gx * imageRect.width()
            canvas.drawLine(xPx, imageRect.top, xPx, imageRect.bottom, guidePaint)
        }
        activeGuideNormY?.let { gy ->
            val yPx = imageRect.top + gy * imageRect.height()
            canvas.drawLine(imageRect.left, yPx, imageRect.right, yPx, guidePaint)
        }

        if (showSelectionOutline && selectedLayerId != null && !eyedropperActive) {
            val activeBox = resolveSelectionBounds(selectedLayerId)
            if (activeBox != null && !activeBox.isEmpty) {
                val lockMode = snapshot.getOverlayLockMode(selectedLayerId)
                val isTransformLocked = lockMode.blocksTransform()
                canvas.drawRoundRect(
                    activeBox,
                    6f * density,
                    6f * density,
                    if (lockMode.isLocked()) lockedSelectionPaint else selectionPaint
                )

                if (!isTransformLocked) {
                    val hr = 5.5f * density
                    // 4 Corner Resize Handles
                    drawCornerHandle(canvas, activeBox.left, activeBox.top, hr)
                    drawCornerHandle(canvas, activeBox.right, activeBox.top, hr)
                    drawCornerHandle(canvas, activeBox.left, activeBox.bottom, hr)
                    drawCornerHandle(canvas, activeBox.right, activeBox.bottom, hr)

                    // Top-center Rotation Handle + Stem
                    val rotX = activeBox.centerX()
                    val rotY = (activeBox.top - rotateHandleOffsetPx).coerceAtLeast(16f * density)
                    canvas.drawLine(activeBox.centerX(), activeBox.top, rotX, rotY + hr, stemPaint)
                    canvas.drawCircle(rotX, rotY, hr * 1.15f, rotateFillPaint)
                    canvas.drawCircle(rotX, rotY, hr * 1.15f, rotateStrokePaint)

                    if (activeDragHandle == DragHandle.ROTATE) {
                        val deg = ObjectTransformManager.getTransformInfo(snapshot, selectedLayerId)
                            ?.rotationDegrees?.roundToInt() ?: 0
                        val hudY = (rotY - 22f * density).coerceAtLeast(18f * density)
                        val pillRect = RectF(rotX - 24f * density, hudY - 11f * density, rotX + 24f * density, hudY + 11f * density)
                        canvas.drawRoundRect(pillRect, 10f * density, 10f * density, hudBgPaint)
                        canvas.drawText("${deg}°", rotX, hudY + 4f * density, hudTextPaint)
                    }
                }
            }
        }

        if (eyedropperActive && eyedropperTouchX >= 0f && eyedropperTouchY >= 0f) {
            val radius = 26f * density
            val cy = (eyedropperTouchY - 52f * density).coerceAtLeast(radius + 8f * density)
            loupeFillPaint.color = sampledPreviewColor
            canvas.drawCircle(eyedropperTouchX, cy, radius, loupeFillPaint)
            canvas.drawCircle(eyedropperTouchX, cy, radius, loupeRingPaint)
            canvas.drawCircle(eyedropperTouchX, eyedropperTouchY, 5f * density, loupeRingPaint)
        }
    }

    private fun drawCornerHandle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, handleFillPaint)
        canvas.drawCircle(cx, cy, r, handleStrokePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageRect.width() <= 1f || imageRect.height() <= 1f) return false

        if (eyedropperActive) {
            return handleEyedropperTouch(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lockNotifiedThisGesture = false
                activeGuideNormX = null
                activeGuideNormY = null

                // 1. Check active selection transform handles first
                if (showSelectionOutline && selectedLayerId != null) {
                    val selId = selectedLayerId!!
                    val activeBox = resolveSelectionBounds(selId)
                    if (activeBox != null && !activeBox.isEmpty) {
                        val handle = hitTestTransformHandle(activeBox, event.x, event.y)
                        if (handle != DragHandle.NONE) {
                            if (snapshot.getOverlayLockMode(selId).blocksTransform()) {
                                onLockedLayerTouched?.invoke(selId)
                                lockNotifiedThisGesture = true
                                activeLayerId = selId
                                activeDragHandle = DragHandle.NONE
                                return true
                            }
                            activeLayerId = selId
                            activeDragHandle = handle
                            lastTouchX = event.x
                            lastTouchY = event.y
                            handlePrevDx = (event.x - activeBox.centerX()).let { if (abs(it) < 12f) 12f else it }
                            handlePrevDy = (event.y - activeBox.centerY()).let { if (abs(it) < 12f) 12f else it }
                            onLayerSelected?.invoke(selId)
                            invalidate()
                            return true
                        }
                    }
                }

                // 2. Check object hitboxes top-to-bottom
                val hit = hitBoxes.asReversed().firstOrNull { box ->
                    val expanded = RectF(
                        box.bounds.left - touchSlopPx,
                        box.bounds.top - touchSlopPx,
                        box.bounds.right + touchSlopPx,
                        box.bounds.bottom + touchSlopPx
                    )
                    expanded.contains(event.x, event.y)
                } ?: return false

                // If currently selected layer is this layer's parent group, keep transforming the group!
                val parentGroupId = snapshot.getOverlayParentGroupId(hit.layerId)
                val targetId = if (parentGroupId != null && selectedLayerId == parentGroupId) {
                    parentGroupId
                } else {
                    hit.layerId
                }

                activeLayerId = targetId
                activeDragHandle = DragHandle.MOVE
                lastTouchX = event.x
                lastTouchY = event.y
                isMultiTouchGesture = false
                onLayerSelected?.invoke(targetId)
                if (snapshot.getOverlayLockMode(targetId).blocksMove()) {
                    onLockedLayerTouched?.invoke(targetId)
                    lockNotifiedThisGesture = true
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val id = activeLayerId
                if (id != null && event.pointerCount >= 2) {
                    if (snapshot.getOverlayLockMode(id).blocksTransform()) {
                        if (!lockNotifiedThisGesture) {
                            onLockedLayerTouched?.invoke(id)
                            lockNotifiedThisGesture = true
                        }
                        return true
                    }
                    isMultiTouchGesture = true
                    activeDragHandle = DragHandle.NONE
                    prevSpan = pointerSpan(event)
                    prevAngleDeg = pointerAngle(event)
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val id = activeLayerId ?: return false
                val lock = snapshot.getOverlayLockMode(id)

                if (isMultiTouchGesture && event.pointerCount >= 2) {
                    if (lock.blocksTransform()) return true
                    val curSpan = pointerSpan(event)
                    val curAngle = pointerAngle(event)
                    val scaleFactor = if (prevSpan > 12f) (curSpan / prevSpan).coerceIn(0.85f, 1.18f) else 1f
                    var dAngle = curAngle - prevAngleDeg
                    if (dAngle > 180f) dAngle -= 360f
                    if (dAngle < -180f) dAngle += 360f
                    prevSpan = curSpan
                    prevAngleDeg = curAngle
                    onLayerTransformGesture?.invoke(id, scaleFactor, dAngle)
                    return true
                }

                val box = resolveSelectionBounds(id)
                when (activeDragHandle) {
                    DragHandle.ROTATE -> {
                        if (lock.blocksTransform()) return true
                        if (box != null) {
                            val angleRad = atan2((event.y - box.centerY()).toDouble(), (event.x - box.centerX()).toDouble())
                            val deg = ObjectTransformManager.wrapDegrees(Math.toDegrees(angleRad).toFloat() + 90f)
                            onLayerRotated?.invoke(id, deg)
                            invalidate()
                        }
                        return true
                    }

                    DragHandle.CORNER_TL,
                    DragHandle.CORNER_TR,
                    DragHandle.CORNER_BL,
                    DragHandle.CORNER_BR -> {
                        if (lock.blocksTransform()) return true
                        if (box != null) {
                            val cx = box.centerX()
                            val cy = box.centerY()
                            val curDx = event.x - cx
                            val curDy = event.y - cy
                            val prevDist = hypot(handlePrevDx.toDouble(), handlePrevDy.toDouble()).toFloat().coerceAtLeast(12f)
                            val curDist = hypot(curDx.toDouble(), curDy.toDouble()).toFloat().coerceAtLeast(12f)

                            val fx = (abs(curDx) / abs(handlePrevDx).coerceAtLeast(12f)).coerceIn(0.82f, 1.22f)
                            val fy = (abs(curDy) / abs(handlePrevDy).coerceAtLeast(12f)).coerceIn(0.82f, 1.22f)
                            val uniform = (curDist / prevDist).coerceIn(0.82f, 1.22f)

                            handlePrevDx = if (abs(curDx) < 12f) 12f else curDx
                            handlePrevDy = if (abs(curDy) < 12f) 12f else curDy

                            if (snapshot.isAspectLocked(id)) {
                                onLayerResized?.invoke(id, uniform, uniform)
                            } else {
                                onLayerResized?.invoke(id, fx, fy)
                            }
                        }
                        return true
                    }

                    DragHandle.MOVE -> {
                        if (lock.blocksMove()) return true
                        val dx = event.x - lastTouchX
                        val dy = event.y - lastTouchY
                        lastTouchX = event.x
                        lastTouchY = event.y

                        val normDx = dx / imageRect.width()
                        val normDy = dy / imageRect.height()

                        val info = ObjectTransformManager.getTransformInfo(snapshot, id) ?: return false
                        val rawX = (info.x + normDx).coerceIn(0.03f, 0.97f)
                        val rawY = (info.y + normDy).coerceIn(0.03f, 0.97f)
                        val snapped = ObjectAlignmentManager.snapPosition(snapshot, id, rawX, rawY)
                        activeGuideNormX = snapped.verticalGuideNormX
                        activeGuideNormY = snapped.horizontalGuideNormY
                        onLayerMoved?.invoke(id, snapped.x, snapped.y)
                        invalidate()
                        return true
                    }

                    DragHandle.NONE -> return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    isMultiTouchGesture = false
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    if (remainingIdx < event.pointerCount) {
                        lastTouchX = event.getX(remainingIdx)
                        lastTouchY = event.getY(remainingIdx)
                    }
                }
                return activeLayerId != null
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeLayerId != null) {
                    val wasLocked = snapshot.getOverlayLockMode(activeLayerId).blocksMove() &&
                        snapshot.getOverlayLockMode(activeLayerId).blocksTransform()
                    activeLayerId = null
                    activeDragHandle = DragHandle.NONE
                    isMultiTouchGesture = false
                    activeGuideNormX = null
                    activeGuideNormY = null
                    lockNotifiedThisGesture = false
                    invalidate()
                    if (!wasLocked) {
                        onLayerDragFinished?.invoke()
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun hitTestTransformHandle(box: RectF, x: Float, y: Float): DragHandle {
        val rotX = box.centerX()
        val rotY = (box.top - rotateHandleOffsetPx).coerceAtLeast(16f * density)
        if (hypot((x - rotX).toDouble(), (y - rotY).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.ROTATE
        }
        if (hypot((x - box.left).toDouble(), (y - box.top).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_TL
        }
        if (hypot((x - box.right).toDouble(), (y - box.top).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_TR
        }
        if (hypot((x - box.left).toDouble(), (y - box.bottom).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_BL
        }
        if (hypot((x - box.right).toDouble(), (y - box.bottom).toDouble()) <= handleHitRadiusPx) {
            return DragHandle.CORNER_BR
        }
        return DragHandle.NONE
    }

    private fun handleEyedropperTouch(event: MotionEvent): Boolean {
        val x = event.x.coerceIn(imageRect.left, imageRect.right)
        val y = event.y.coerceIn(imageRect.top, imageRect.bottom)
        eyedropperTouchX = x
        eyedropperTouchY = y

        val bmp = sampleSourceBitmap
        if (bmp != null && !bmp.isRecycled && imageRect.width() > 1f && imageRect.height() > 1f) {
            val u = ((x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val v = ((y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
            val px = (u * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
            val py = (v * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
            sampledPreviewColor = bmp.getPixel(px, py)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                onColorSampled?.invoke(sampledPreviewColor, false)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                onColorSampled?.invoke(sampledPreviewColor, true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                invalidate()
                return true
            }
        }
        return true
    }

    private fun pointerSpan(e: MotionEvent): Float {
        return hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
    }

    private fun pointerAngle(e: MotionEvent): Float {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        return Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
    }
}
