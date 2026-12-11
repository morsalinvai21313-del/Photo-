package com.example.engine

import com.example.model.EditorSnapshot
import kotlin.math.abs

enum class ObjectAlignmentAction {
    CENTER_HORIZONTAL,
    CENTER_VERTICAL,
    CENTER_CANVAS,
    ALIGN_LEFT,
    ALIGN_RIGHT,
    ALIGN_TOP,
    ALIGN_BOTTOM
}

data class SnapResult(
    val x: Float,
    val y: Float,
    val verticalGuideNormX: Float? = null,
    val horizontalGuideNormY: Float? = null
)

object ObjectAlignmentManager {

    private const val EDGE_MARGIN = 0.08f

    fun alignObject(
        snapshot: EditorSnapshot,
        targetId: String,
        action: ObjectAlignmentAction
    ): EditorSnapshot {
        val info = ObjectTransformManager.getTransformInfo(snapshot, targetId) ?: return snapshot
        if (info.moveBlocked) return snapshot

        val halfW = (info.widthRatio * 0.5f).coerceIn(0.03f, 0.48f)
        val halfH = (info.heightRatio * 0.5f).coerceIn(0.03f, 0.48f)

        val nextX = when (action) {
            ObjectAlignmentAction.CENTER_HORIZONTAL,
            ObjectAlignmentAction.CENTER_CANVAS -> 0.5f
            ObjectAlignmentAction.ALIGN_LEFT -> (halfW + 0.02f).coerceIn(0.04f, 0.90f)
            ObjectAlignmentAction.ALIGN_RIGHT -> (1f - halfW - 0.02f).coerceIn(0.10f, 0.96f)
            else -> info.x
        }

        val nextY = when (action) {
            ObjectAlignmentAction.CENTER_VERTICAL,
            ObjectAlignmentAction.CENTER_CANVAS -> 0.5f
            ObjectAlignmentAction.ALIGN_TOP -> (halfH + 0.02f).coerceIn(0.04f, 0.90f)
            ObjectAlignmentAction.ALIGN_BOTTOM -> (1f - halfH - 0.02f).coerceIn(0.10f, 0.96f)
            else -> info.y
        }

        return ObjectTransformManager.moveObject(snapshot, targetId, nextX, nextY)
    }

    fun snapPosition(
        snapshot: EditorSnapshot,
        movingId: String,
        rawX: Float,
        rawY: Float,
        threshold: Float = 0.022f
    ): SnapResult {
        val clampedX = rawX.coerceIn(0.03f, 0.97f)
        val clampedY = rawY.coerceIn(0.03f, 0.97f)
        if (!snapshot.snappingEnabled) {
            return SnapResult(clampedX, clampedY)
        }

        val xCandidates = mutableListOf(0.5f, EDGE_MARGIN, 1f - EDGE_MARGIN)
        val yCandidates = mutableListOf(0.5f, EDGE_MARGIN, 1f - EDGE_MARGIN)

        val movingGroupChildren = snapshot.findGroup(movingId)?.let {
            snapshot.getGroupChildIds(it.id).toSet()
        } ?: emptySet()

        snapshot.textLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.shapeLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.stickerLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.imageOverlays.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }
        snapshot.mergedLayers.forEach {
            if (it.id != movingId && it.id !in movingGroupChildren && it.isVisible) {
                xCandidates.add(it.x)
                yCandidates.add(it.y)
            }
        }

        var snappedX = clampedX
        var vGuide: Float? = null
        var bestDx = threshold
        xCandidates.forEach { target ->
            val d = abs(clampedX - target)
            if (d < bestDx) {
                bestDx = d
                snappedX = target
                vGuide = target
            }
        }

        var snappedY = clampedY
        var hGuide: Float? = null
        var bestDy = threshold
        yCandidates.forEach { target ->
            val d = abs(clampedY - target)
            if (d < bestDy) {
                bestDy = d
                snappedY = target
                hGuide = target
            }
        }

        return SnapResult(
            x = snappedX,
            y = snappedY,
            verticalGuideNormX = vGuide,
            horizontalGuideNormY = hGuide
        )
    }
}
