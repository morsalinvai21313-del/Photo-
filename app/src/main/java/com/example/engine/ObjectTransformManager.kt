package com.example.engine

import com.example.model.EditorSnapshot
import com.example.model.ImageOverlayLayer
import com.example.model.MergedOverlayLayer
import com.example.model.ShapeOverlayLayer
import com.example.model.StickerOverlayLayer
import com.example.model.TextOverlayLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class ObjectTransformInfo(
    val targetId: String,
    val isGroup: Boolean,
    val x: Float,
    val y: Float,
    val widthRatio: Float,
    val heightRatio: Float,
    val scale: Float,
    val rotationDegrees: Float,
    val aspectLocked: Boolean,
    val moveBlocked: Boolean,
    val transformBlocked: Boolean
)

object ObjectTransformManager {

    fun getTransformInfo(snapshot: EditorSnapshot, targetId: String?): ObjectTransformInfo? {
        if (targetId == null) return null
        val lock = snapshot.getOverlayLockMode(targetId)
        val moveBlocked = lock.blocksMove()
        val transformBlocked = lock.blocksTransform()

        snapshot.findGroup(targetId)?.let { group ->
            val children = snapshot.getGroupChildIds(group.id)
            if (children.isEmpty()) {
                return ObjectTransformInfo(
                    targetId = group.id,
                    isGroup = true,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 0.4f,
                    heightRatio = 0.4f,
                    scale = 1f,
                    rotationDegrees = group.rotationDegrees,
                    aspectLocked = true,
                    moveBlocked = moveBlocked,
                    transformBlocked = transformBlocked
                )
            }
            var minX = 1f
            var maxX = 0f
            var minY = 1f
            var maxY = 0f
            children.forEach { cid ->
                getObjectCenterAndSpan(snapshot, cid)?.let { (cx, cy, wr, hr) ->
                    minX = min(minX, cx - wr * 0.5f)
                    maxX = max(maxX, cx + wr * 0.5f)
                    minY = min(minY, cy - hr * 0.5f)
                    maxY = max(maxY, cy + hr * 0.5f)
                }
            }
            return ObjectTransformInfo(
                targetId = group.id,
                isGroup = true,
                x = ((minX + maxX) * 0.5f).coerceIn(0.03f, 0.97f),
                y = ((minY + maxY) * 0.5f).coerceIn(0.03f, 0.97f),
                widthRatio = (maxX - minX).coerceIn(0.08f, 1f),
                heightRatio = (maxY - minY).coerceIn(0.08f, 1f),
                scale = group.scale,
                rotationDegrees = group.rotationDegrees,
                aspectLocked = true,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }

        snapshot.findTextLayer(targetId)?.let { t ->
            return ObjectTransformInfo(
                targetId = t.id,
                isGroup = false,
                x = t.x,
                y = t.y,
                widthRatio = (0.30f * t.scale * t.curve.scaleX).coerceIn(0.06f, 0.95f),
                heightRatio = (0.14f * t.scale * t.curve.scaleY).coerceIn(0.04f, 0.95f),
                scale = t.scale,
                rotationDegrees = t.rotationDegrees,
                aspectLocked = t.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findShapeLayer(targetId)?.let { s ->
            return ObjectTransformInfo(
                targetId = s.id,
                isGroup = false,
                x = s.x,
                y = s.y,
                widthRatio = s.widthRatio,
                heightRatio = s.heightRatio,
                scale = (s.widthRatio / s.type.defaultWidthRatio.coerceAtLeast(0.05f)).coerceIn(0.2f, 4f),
                rotationDegrees = s.rotationDegrees,
                aspectLocked = s.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findStickerLayer(targetId)?.let { st ->
            return ObjectTransformInfo(
                targetId = st.id,
                isGroup = false,
                x = st.x,
                y = st.y,
                widthRatio = st.widthRatio,
                heightRatio = st.heightRatio,
                scale = st.scale,
                rotationDegrees = st.rotationDegrees,
                aspectLocked = st.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findImageOverlay(targetId)?.let { im ->
            return ObjectTransformInfo(
                targetId = im.id,
                isGroup = false,
                x = im.x,
                y = im.y,
                widthRatio = im.widthRatio,
                heightRatio = im.heightRatio,
                scale = (im.widthRatio / 0.42f).coerceIn(0.15f, 3f),
                rotationDegrees = im.rotationDegrees,
                aspectLocked = im.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        snapshot.findMergedLayer(targetId)?.let { mg ->
            return ObjectTransformInfo(
                targetId = mg.id,
                isGroup = false,
                x = mg.x,
                y = mg.y,
                widthRatio = mg.widthRatio,
                heightRatio = mg.heightRatio,
                scale = (mg.widthRatio / 0.5f).coerceIn(0.15f, 3f),
                rotationDegrees = mg.rotationDegrees,
                aspectLocked = mg.aspectLocked,
                moveBlocked = moveBlocked,
                transformBlocked = transformBlocked
            )
        }
        return null
    }

    private fun getObjectCenterAndSpan(snapshot: EditorSnapshot, id: String): FloatArray? {
        snapshot.findTextLayer(id)?.let {
            return floatArrayOf(it.x, it.y, 0.25f * it.scale, 0.12f * it.scale)
        }
        snapshot.findShapeLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio)
        }
        snapshot.findStickerLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio)
        }
        snapshot.findImageOverlay(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio)
        }
        snapshot.findMergedLayer(id)?.let {
            return floatArrayOf(it.x, it.y, it.widthRatio, it.heightRatio)
        }
        return null
    }

    fun moveObject(snapshot: EditorSnapshot, targetId: String, newX: Float, newY: Float): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksMove()) return snapshot
        val clampedX = newX.coerceIn(0.03f, 0.97f)
        val clampedY = newY.coerceIn(0.03f, 0.97f)

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id) ?: return snapshot
            val dx = clampedX - info.x
            val dy = clampedY - info.y
            return shiftChildren(snapshot, snapshot.getGroupChildIds(group.id).toSet(), dx, dy)
        }

        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) it.copy(x = clampedX, y = clampedY) else it
            }
        )
    }

    fun resizeObjectByFactors(
        snapshot: EditorSnapshot,
        targetId: String,
        scaleFactorX: Float,
        scaleFactorY: Float
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot
        val aspectLocked = snapshot.isAspectLocked(targetId)
        val fx = scaleFactorX.coerceIn(0.70f, 1.40f)
        val fy = if (aspectLocked) fx else scaleFactorY.coerceIn(0.70f, 1.40f)

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id) ?: return snapshot
            val childSet = snapshot.getGroupChildIds(group.id).toSet()
            val factor = ((fx + fy) * 0.5f).coerceIn(0.75f, 1.35f)
            return snapshot.copy(
                groups = snapshot.groups.map {
                    if (it.id == group.id) it.copy(scale = (it.scale * factor).coerceIn(0.25f, 3.0f)) else it
                },
                textLayers = snapshot.textLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        scaleText(it, factor, factor, aspectLocked = true).copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(0.03f, 0.97f),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(0.03f, 0.97f)
                        )
                    } else it
                },
                shapeLayers = snapshot.shapeLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(0.03f, 0.97f),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(0.03f, 0.97f),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.05f, 0.98f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.04f, 0.98f)
                        )
                    } else it
                },
                stickerLayers = snapshot.stickerLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        scaleSticker(it, factor, factor, aspectLocked = true).copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(0.03f, 0.97f),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(0.03f, 0.97f)
                        )
                    } else it
                },
                imageOverlays = snapshot.imageOverlays.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(0.03f, 0.97f),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(0.03f, 0.97f),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.06f, 0.98f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.06f, 0.98f)
                        )
                    } else it
                },
                mergedLayers = snapshot.mergedLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        it.copy(
                            x = (info.x + (it.x - info.x) * factor).coerceIn(0.01f, 0.99f),
                            y = (info.y + (it.y - info.y) * factor).coerceIn(0.01f, 0.99f),
                            widthRatio = (it.widthRatio * factor).coerceIn(0.01f, 4.0f),
                            heightRatio = (it.heightRatio * factor).coerceIn(0.01f, 4.0f)
                        )
                    } else it
                }
            )
        }

        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) scaleText(it, fx, fy, aspectLocked) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.05f, 0.98f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.04f, 0.98f)
                    )
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) scaleSticker(it, fx, fy, aspectLocked) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.06f, 0.98f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.06f, 0.98f)
                    )
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * fx).coerceIn(0.01f, 4.0f),
                        heightRatio = (it.heightRatio * fy).coerceIn(0.01f, 4.0f)
                    )
                } else it
            }
        )
    }

    fun setObjectWidthHeight(
        snapshot: EditorSnapshot,
        targetId: String,
        newWidthRatio: Float?,
        newHeightRatio: Float?
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot
        val info = getTransformInfo(snapshot, targetId) ?: return snapshot
        val fx = newWidthRatio?.let { (it / info.widthRatio.coerceAtLeast(0.04f)).coerceIn(0.15f, 5f) }
        val fy = newHeightRatio?.let { (it / info.heightRatio.coerceAtLeast(0.04f)).coerceIn(0.15f, 5f) }

        val targetFx: Float
        val targetFy: Float
        if (info.aspectLocked) {
            val uniform = fx ?: fy ?: 1f
            targetFx = uniform
            targetFy = uniform
        } else {
            targetFx = fx ?: 1f
            targetFy = fy ?: 1f
        }

        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) scaleText(it, targetFx, targetFy, info.aspectLocked) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.05f, 0.98f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.04f, 0.98f)
                    )
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) scaleSticker(it, targetFx, targetFy, info.aspectLocked) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.06f, 0.98f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.06f, 0.98f)
                    )
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) {
                    it.copy(
                        widthRatio = (it.widthRatio * targetFx).coerceIn(0.01f, 4.0f),
                        heightRatio = (it.heightRatio * targetFy).coerceIn(0.01f, 4.0f)
                    )
                } else it
            }
        )
    }

    fun setObjectScale(snapshot: EditorSnapshot, targetId: String, newScale: Float): EditorSnapshot {
        val info = getTransformInfo(snapshot, targetId) ?: return snapshot
        val ratio = (newScale / info.scale.coerceAtLeast(0.05f)).coerceIn(0.2f, 4f)
        return resizeObjectByFactors(snapshot, targetId, ratio, ratio)
    }

    fun setObjectRotation(
        snapshot: EditorSnapshot,
        targetId: String,
        angleDegrees: Float,
        isDelta: Boolean = false
    ): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksTransform()) return snapshot

        snapshot.findGroup(targetId)?.let { group ->
            val info = getTransformInfo(snapshot, group.id) ?: return snapshot
            val targetAngle = if (isDelta) wrapDegrees(group.rotationDegrees + angleDegrees) else wrapDegrees(angleDegrees)
            val delta = targetAngle - group.rotationDegrees
            val rad = delta * (PI / 180.0)
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val childSet = snapshot.getGroupChildIds(group.id).toSet()

            fun rotatePt(px: Float, py: Float): Pair<Float, Float> {
                val dx = px - info.x
                val dy = py - info.y
                return (info.x + dx * c - dy * s).coerceIn(0.03f, 0.97f) to
                    (info.y + dx * s + dy * c).coerceIn(0.03f, 0.97f)
            }

            return snapshot.copy(
                groups = snapshot.groups.map {
                    if (it.id == group.id) it.copy(rotationDegrees = targetAngle) else it
                },
                textLayers = snapshot.textLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                shapeLayers = snapshot.shapeLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                stickerLayers = snapshot.stickerLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                imageOverlays = snapshot.imageOverlays.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                },
                mergedLayers = snapshot.mergedLayers.map {
                    if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksTransform()) {
                        val (nx, ny) = rotatePt(it.x, it.y)
                        it.copy(x = nx, y = ny, rotationDegrees = wrapDegrees(it.rotationDegrees + delta))
                    } else it
                }
            )
        }

        fun resolve(cur: Float): Float =
            if (isDelta) wrapDegrees(cur + angleDegrees) else wrapDegrees(angleDegrees)

        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = resolve(it.rotationDegrees)) else it
            }
        )
    }

    fun setAspectLocked(snapshot: EditorSnapshot, targetId: String, locked: Boolean): EditorSnapshot {
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == targetId) it.copy(aspectLocked = locked) else it }
        )
    }

    fun getObjectOpacity(snapshot: EditorSnapshot, targetId: String?): Float {
        if (targetId == null) return 1f
        snapshot.findGroup(targetId)?.let { return it.opacity }
        return snapshot.findTextLayer(targetId)?.opacity
            ?: snapshot.findShapeLayer(targetId)?.opacity
            ?: snapshot.findStickerLayer(targetId)?.opacity
            ?: snapshot.findImageOverlay(targetId)?.opacity
            ?: snapshot.findMergedLayer(targetId)?.opacity
            ?: 1f
    }

    fun setObjectOpacity(snapshot: EditorSnapshot, targetId: String, opacity: Float): EditorSnapshot {
        if (snapshot.getOverlayLockMode(targetId).blocksEdit()) return snapshot
        val clamped = opacity.coerceIn(0f, 1f)
        snapshot.findGroup(targetId)?.let {
            return snapshot.copy(
                groups = snapshot.groups.map { g -> if (g.id == targetId) g.copy(opacity = clamped) else g }
            )
        }
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == targetId) it.copy(opacity = clamped) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == targetId) it.copy(opacity = clamped) else it }
        )
    }

    private fun shiftChildren(
        snapshot: EditorSnapshot,
        childSet: Set<String>,
        dx: Float,
        dy: Float
    ): EditorSnapshot {
        return snapshot.copy(
            textLayers = snapshot.textLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(0.03f, 0.97f), y = (it.y + dy).coerceIn(0.03f, 0.97f))
                } else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(0.03f, 0.97f), y = (it.y + dy).coerceIn(0.03f, 0.97f))
                } else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(0.03f, 0.97f), y = (it.y + dy).coerceIn(0.03f, 0.97f))
                } else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(0.03f, 0.97f), y = (it.y + dy).coerceIn(0.03f, 0.97f))
                } else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id in childSet && !snapshot.getOverlayLockMode(it.id).blocksMove()) {
                    it.copy(x = (it.x + dx).coerceIn(0.03f, 0.97f), y = (it.y + dy).coerceIn(0.03f, 0.97f))
                } else it
            }
        )
    }

    private fun scaleText(t: TextOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): TextOverlayLayer {
        return if (aspectLocked) {
            t.copy(scale = (t.scale * fx).coerceIn(0.35f, 3.0f))
        } else {
            t.copy(
                curve = t.curve.copy(
                    scaleX = (t.curve.scaleX * fx).coerceIn(0.5f, 2.0f),
                    scaleY = (t.curve.scaleY * fy).coerceIn(0.5f, 2.0f)
                )
            )
        }
    }

    private fun scaleSticker(st: StickerOverlayLayer, fx: Float, fy: Float, aspectLocked: Boolean): StickerOverlayLayer {
        return if (aspectLocked) {
            val nextScale = (st.scale * fx).coerceIn(0.06f, 0.85f)
            val ratio = (nextScale / st.scale.coerceAtLeast(0.05f))
            st.copy(
                scale = nextScale,
                widthRatio = (st.widthRatio * ratio).coerceIn(0.06f, 0.90f),
                heightRatio = (st.heightRatio * ratio).coerceIn(0.06f, 0.90f)
            )
        } else {
            val nextW = (st.widthRatio * fx).coerceIn(0.06f, 0.90f)
            val nextH = (st.heightRatio * fy).coerceIn(0.06f, 0.90f)
            st.copy(
                widthRatio = nextW,
                heightRatio = nextH,
                scale = max(nextW, nextH)
            )
        }
    }

    fun wrapDegrees(deg: Float): Float {
        var r = deg % 360f
        if (r > 180f) r -= 360f
        if (r < -180f) r += 360f
        return r
    }
}
