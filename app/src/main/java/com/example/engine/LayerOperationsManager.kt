package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.EditorLayerItem
import com.example.model.EditorSnapshot
import com.example.model.LayerGroup
import com.example.model.LayerLockMode
import com.example.model.MergedOverlayLayer
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class LayerZOrderAction {
    BRING_TO_FRONT,
    MOVE_FORWARD,
    MOVE_BACKWARD,
    SEND_TO_BACK
}

object LayerOperationsManager {

    fun setLockMode(snapshot: EditorSnapshot, id: String, mode: LayerLockMode): EditorSnapshot {
        val lockedBool = mode.isLocked()
        return when (id) {
            EditorLayerItem.LAYER_MAIN_IMAGE_ID -> snapshot.copy(imageLayerLockMode = mode)
            EditorLayerItem.LAYER_BACKGROUND_ID -> snapshot.copy(backgroundLockMode = mode)
            else -> snapshot.copy(
                groups = snapshot.groups.map { if (it.id == id) it.copy(lockMode = mode) else it },
                textLayers = snapshot.textLayers.map {
                    if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
                },
                shapeLayers = snapshot.shapeLayers.map {
                    if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
                },
                stickerLayers = snapshot.stickerLayers.map {
                    if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
                },
                imageOverlays = snapshot.imageOverlays.map {
                    if (it.id == id) it.copy(lockMode = mode) else it
                },
                mergedLayers = snapshot.mergedLayers.map {
                    if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
                }
            )
        }
    }

    fun toggleVisibility(snapshot: EditorSnapshot, id: String): EditorSnapshot {
        return when (id) {
            EditorLayerItem.LAYER_MAIN_IMAGE_ID -> snapshot.copy(imageLayerVisible = !snapshot.imageLayerVisible)
            EditorLayerItem.LAYER_BACKGROUND_ID -> snapshot.copy(
                background = snapshot.background.copy(isVisible = !snapshot.background.isVisible)
            )
            else -> snapshot.copy(
                groups = snapshot.groups.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
                textLayers = snapshot.textLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
                shapeLayers = snapshot.shapeLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
                stickerLayers = snapshot.stickerLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
                imageOverlays = snapshot.imageOverlays.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
                mergedLayers = snapshot.mergedLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it }
            )
        }
    }

    fun renameLayer(snapshot: EditorSnapshot, id: String, newName: String): EditorSnapshot {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return snapshot
        return snapshot.copy(
            groups = snapshot.groups.map { if (it.id == id) it.copy(name = cleaned) else it },
            textLayers = snapshot.textLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == id) it.copy(customName = cleaned) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == id) it.copy(customName = cleaned) else it }
        )
    }

    fun deleteByIds(snapshot: EditorSnapshot, ids: Set<String>): EditorSnapshot {
        if (ids.isEmpty()) return snapshot
        val expandedIds = ids.toMutableSet()
        ids.forEach { id ->
            if (snapshot.findGroup(id) != null) {
                expandedIds.addAll(snapshot.getGroupChildIds(id))
            }
        }
        val deleteBg = EditorLayerItem.LAYER_BACKGROUND_ID in expandedIds
        val nextSnap = snapshot.copy(
            background = if (deleteBg) BackgroundState(mode = BackgroundMode.NONE) else snapshot.background,
            groups = snapshot.groups.filterNot { it.id in expandedIds },
            textLayers = snapshot.textLayers.filterNot { it.id in expandedIds },
            shapeLayers = snapshot.shapeLayers.filterNot { it.id in expandedIds },
            stickerLayers = snapshot.stickerLayers.filterNot { it.id in expandedIds },
            imageOverlays = snapshot.imageOverlays.filterNot { it.id in expandedIds },
            mergedLayers = snapshot.mergedLayers.filterNot { it.id in expandedIds },
            overlayOrder = snapshot.overlayOrder.filterNot { it in expandedIds }
        )
        return pruneEmptyGroups(nextSnap)
    }

    fun duplicateById(snapshot: EditorSnapshot, id: String): Pair<EditorSnapshot, String?> {
        snapshot.findGroup(id)?.let { grp ->
            val newGroupId = "group_${UUID.randomUUID()}"
            val newGroup = grp.copy(id = newGroupId, name = "${grp.name} Copy", lockMode = LayerLockMode.NONE)
            val childIds = snapshot.getGroupChildIds(grp.id)
            var updated = snapshot.copy(groups = snapshot.groups + newGroup)
            childIds.forEach { cid ->
                val (nextSnap, _) = duplicateOverlayChild(updated, cid, targetGroupId = newGroupId)
                updated = nextSnap
            }
            return updated to newGroupId
        }
        return duplicateOverlayChild(snapshot, id, targetGroupId = snapshot.getOverlayParentGroupId(id))
    }

    private fun duplicateOverlayChild(
        snapshot: EditorSnapshot,
        id: String,
        targetGroupId: String?
    ): Pair<EditorSnapshot, String?> {
        val order = snapshot.effectiveOverlayOrder().toMutableList()
        snapshot.findTextLayer(id)?.let { src ->
            val newId = "text_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = (src.x + 0.04f).coerceIn(0.08f, 0.92f),
                y = (src.y + 0.04f).coerceIn(0.08f, 0.92f),
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            return snapshot.copy(textLayers = snapshot.textLayers + copy, overlayOrder = order) to newId
        }
        snapshot.findShapeLayer(id)?.let { src ->
            val newId = "shape_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = (src.x + 0.04f).coerceIn(0.08f, 0.92f),
                y = (src.y + 0.04f).coerceIn(0.08f, 0.92f),
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            return snapshot.copy(shapeLayers = snapshot.shapeLayers + copy, overlayOrder = order) to newId
        }
        snapshot.findStickerLayer(id)?.let { src ->
            val newId = "sticker_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = (src.x + 0.04f).coerceIn(0.08f, 0.92f),
                y = (src.y + 0.04f).coerceIn(0.08f, 0.92f),
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            return snapshot.copy(stickerLayers = snapshot.stickerLayers + copy, overlayOrder = order) to newId
        }
        snapshot.findImageOverlay(id)?.let { src ->
            val newId = "img_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = (src.x + 0.04f).coerceIn(0.08f, 0.92f),
                y = (src.y + 0.04f).coerceIn(0.08f, 0.92f),
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            return snapshot.copy(imageOverlays = snapshot.imageOverlays + copy, overlayOrder = order) to newId
        }
        snapshot.findMergedLayer(id)?.let { src ->
            val newId = "merged_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = (src.x + 0.04f).coerceIn(0.08f, 0.92f),
                y = (src.y + 0.04f).coerceIn(0.08f, 0.92f),
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            return snapshot.copy(mergedLayers = snapshot.mergedLayers + copy, overlayOrder = order) to newId
        }
        return snapshot to null
    }

    fun groupSelectedLayers(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        groupName: String = "Group ${snapshot.groups.size + 1}"
    ): Pair<EditorSnapshot, String?> {
        val validOverlayIds = expandToOverlayIds(snapshot, selectedIds)
        if (validOverlayIds.size < 2) return snapshot to null

        val groupId = "group_${UUID.randomUUID()}"
        val group = LayerGroup(id = groupId, name = groupName)
        val nextSnap = snapshot.copy(
            groups = snapshot.groups + group,
            textLayers = snapshot.textLayers.map { if (it.id in validOverlayIds) it.copy(parentGroupId = groupId) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id in validOverlayIds) it.copy(parentGroupId = groupId) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id in validOverlayIds) it.copy(parentGroupId = groupId) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id in validOverlayIds) it.copy(parentGroupId = groupId) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id in validOverlayIds) it.copy(parentGroupId = groupId) else it }
        )
        return pruneEmptyGroups(nextSnap) to groupId
    }

    fun ungroup(snapshot: EditorSnapshot, groupId: String): EditorSnapshot {
        if (snapshot.findGroup(groupId) == null) return snapshot
        return snapshot.copy(
            groups = snapshot.groups.filterNot { it.id == groupId },
            textLayers = snapshot.textLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = null) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = null) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = null) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = null) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = null) else it }
        )
    }

    fun toggleGroupCollapsed(snapshot: EditorSnapshot, groupId: String): EditorSnapshot {
        return snapshot.copy(
            groups = snapshot.groups.map {
                if (it.id == groupId) it.copy(isCollapsed = !it.isCollapsed) else it
            }
        )
    }

    fun moveZOrder(snapshot: EditorSnapshot, layerId: String, action: LayerZOrderAction): EditorSnapshot {
        val order = snapshot.effectiveOverlayOrder().toMutableList()
        if (order.size < 2) return snapshot

        // Note: overlayOrder stores bottom-to-top (index 0 = bottom, last index = frontmost).
        val targetBlock = if (snapshot.findGroup(layerId) != null) {
            order.filter { snapshot.getOverlayParentGroupId(it) == layerId }
        } else {
            listOf(layerId)
        }
        if (targetBlock.isEmpty() || targetBlock.any { it !in order }) return snapshot

        val firstIdx = order.indexOf(targetBlock.first())
        val lastIdx = order.indexOf(targetBlock.last())

        order.removeAll(targetBlock)
        val insertIndex = when (action) {
            LayerZOrderAction.BRING_TO_FRONT -> order.size
            LayerZOrderAction.SEND_TO_BACK -> 0
            LayerZOrderAction.MOVE_FORWARD -> (firstIdx + 1).coerceAtMost(order.size)
            LayerZOrderAction.MOVE_BACKWARD -> (firstIdx - 1).coerceAtLeast(0)
        }
        // Only apply if changed
        order.addAll(insertIndex, targetBlock)
        return if (order == snapshot.effectiveOverlayOrder() && lastIdx >= firstIdx) {
            snapshot
        } else {
            snapshot.copy(overlayOrder = order)
        }
    }

    fun reorderFromTopDownUiList(snapshot: EditorSnapshot, topDownOverlayIds: List<String>): EditorSnapshot {
        val currentOrder = snapshot.effectiveOverlayOrder()
        val validSet = currentOrder.toSet()
        // UI list shows top-most first, while overlayOrder stores bottom-to-top
        val reversedBottomToTop = topDownOverlayIds.asReversed().filter { it in validSet }.toMutableList()
        currentOrder.forEach { id ->
            if (id !in reversedBottomToTop) reversedBottomToTop.add(0, id)
        }
        return snapshot.copy(overlayOrder = reversedBottomToTop)
    }

    fun expandToOverlayIds(snapshot: EditorSnapshot, selectedIds: Set<String>): Set<String> {
        val validAll = snapshot.effectiveOverlayOrder().toSet()
        val result = linkedSetOf<String>()
        selectedIds.forEach { id ->
            if (id in validAll) {
                result.add(id)
            } else if (snapshot.findGroup(id) != null) {
                result.addAll(snapshot.getGroupChildIds(id))
            }
        }
        return result
    }

    fun mergeSelectedLayers(
        context: Context,
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        canvasWidth: Int,
        canvasHeight: Int
    ): EditorSnapshot? {
        val targetIds = expandToOverlayIds(snapshot, selectedIds)
        if (targetIds.size < 2) return null

        val w = canvasWidth.coerceIn(256, 2048)
        val h = canvasHeight.coerceIn(256, 2048)
        val fullBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val fullCanvas = Canvas(fullBmp)

        val selectedOnlySnapshot = snapshot.copy(
            textLayers = snapshot.textLayers.filter { it.id in targetIds },
            shapeLayers = snapshot.shapeLayers.filter { it.id in targetIds },
            stickerLayers = snapshot.stickerLayers.filter { it.id in targetIds },
            imageOverlays = snapshot.imageOverlays.filter { it.id in targetIds },
            mergedLayers = snapshot.mergedLayers.filter { it.id in targetIds },
            overlayOrder = snapshot.effectiveOverlayOrder().filter { it in targetIds }
        )

        val boxes = ImageOverlayRenderer.drawOverlays(
            context = context,
            canvas = fullCanvas,
            imageRect = RectF(0f, 0f, w.toFloat(), h.toFloat()),
            snapshot = selectedOnlySnapshot,
            usePreviewCache = false
        )

        // Compute tight union bounding box including generous effect margin so shadows/3D aren't clipped
        val padPx = max(w, h) * 0.05f
        val union = RectF()
        boxes.forEach { box ->
            if (!box.bounds.isEmpty) union.union(box.bounds)
        }
        if (union.isEmpty) {
            union.set(0f, 0f, w.toFloat(), h.toFloat())
        } else {
            union.inset(-padPx, -padPx)
            union.intersect(0f, 0f, w.toFloat(), h.toFloat())
        }

        val cropX = union.left.roundToInt().coerceIn(0, w - 2)
        val cropY = union.top.roundToInt().coerceIn(0, h - 2)
        val cropW = union.width().roundToInt().coerceIn(2, w - cropX)
        val cropH = union.height().roundToInt().coerceIn(2, h - cropY)

        val croppedBmp = Bitmap.createBitmap(fullBmp, cropX, cropY, cropW, cropH)
        fullBmp.recycle()

        val dir = File(context.cacheDir, "merged_layers").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "merged_${UUID.randomUUID()}.png")
        FileOutputStream(outFile).use { out ->
            croppedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        croppedBmp.recycle()

        val centerNormX = ((cropX + cropW * 0.5f) / w.toFloat()).coerceIn(0.05f, 0.95f)
        val centerNormY = ((cropY + cropH * 0.5f) / h.toFloat()).coerceIn(0.05f, 0.95f)
        val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
        val widthRatio = (cropW / shortSide).coerceIn(0.08f, 1.5f)
        val heightRatio = (cropH / shortSide).coerceIn(0.08f, 1.5f)

        val mergedId = "merged_${UUID.randomUUID()}"
        val mergedLayer = MergedOverlayLayer(
            id = mergedId,
            customName = "Merged (${targetIds.size} layers)",
            bakedPngPath = outFile.absolutePath,
            x = centerNormX,
            y = centerNormY,
            widthRatio = widthRatio,
            heightRatio = heightRatio
        )

        // Preserve stacking index at highest merged layer position, leaving unselected layers untouched
        val currentOrder = snapshot.effectiveOverlayOrder()
        val highestIdx = currentOrder.indexOfLast { it in targetIds }.coerceAtLeast(0)
        val nextOrder = mutableListOf<String>()
        var inserted = false
        currentOrder.forEachIndexed { idx, id ->
            if (idx == highestIdx && !inserted) {
                nextOrder.add(mergedId)
                inserted = true
            }
            if (id !in targetIds) {
                nextOrder.add(id)
            }
        }
        if (!inserted) nextOrder.add(mergedId)

        val result = snapshot.copy(
            textLayers = snapshot.textLayers.filterNot { it.id in targetIds },
            shapeLayers = snapshot.shapeLayers.filterNot { it.id in targetIds },
            stickerLayers = snapshot.stickerLayers.filterNot { it.id in targetIds },
            imageOverlays = snapshot.imageOverlays.filterNot { it.id in targetIds },
            mergedLayers = snapshot.mergedLayers.filterNot { it.id in targetIds } + mergedLayer,
            overlayOrder = nextOrder
        )
        return pruneEmptyGroups(result)
    }

    private fun pruneEmptyGroups(snapshot: EditorSnapshot): EditorSnapshot {
        val aliveGroups = snapshot.groups.filter { grp ->
            snapshot.getGroupChildIds(grp.id).isNotEmpty()
        }
        return if (aliveGroups.size == snapshot.groups.size) snapshot else snapshot.copy(groups = aliveGroups)
    }
}
