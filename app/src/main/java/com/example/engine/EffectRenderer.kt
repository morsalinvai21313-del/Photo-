package com.example.engine

import android.graphics.Bitmap
import android.util.LruCache
import com.example.model.AppliedEffectNode
import com.example.model.LayerBlendMode
import com.example.model.VisualEffectCategory
import com.example.model.VisualEffectType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object EffectRenderer {

    private val stackPreviewCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        stackPreviewCache.evictAll()
    }

    /**
     * Applies a non-destructive stack of [AppliedEffectNode]s sequentially onto [source].
     * Always returns a mutable ARGB_8888 Bitmap (or a new copy if [stack] has no active nodes).
     */
    fun renderEffectStack(
        source: Bitmap,
        stack: List<AppliedEffectNode>,
        useCache: Boolean = true,
        preserveSourceAlpha: Boolean = false
    ): Bitmap {
        val activeNodes = stack.filter { it.enabled }
        if (activeNodes.isEmpty()) {
            return source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val cacheKey = if (useCache) buildStackCacheKey(source, activeNodes, preserveSourceAlpha) else null
        if (cacheKey != null) {
            stackPreviewCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { cached ->
                return cached.copy(Bitmap.Config.ARGB_8888, true)
            }
        }

        var current = source
        activeNodes.forEach { node ->
            val next = applySingleEffect(current, node, preserveSourceAlpha)
            if (current !== source && current !== next && !current.isRecycled) {
                current.recycle()
            }
            current = next
        }

        val finalBmp = if (current === source) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            current
        }

        if (cacheKey != null && finalBmp.byteCount <= 8 * 1024 * 1024) {
            stackPreviewCache.put(cacheKey, finalBmp.copy(Bitmap.Config.ARGB_8888, false))
        }

        return finalBmp
    }

    fun applySingleEffect(
        source: Bitmap,
        node: AppliedEffectNode,
        preserveSourceAlpha: Boolean = false
    ): Bitmap {
        if (!node.enabled) return source.copy(Bitmap.Config.ARGB_8888, true)
        val opacity = (node.params.opacity / 100f).coerceIn(0f, 1f)
        if (opacity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val maskAlpha = MaskRenderer.renderMaskAlpha(source.width, source.height, node.mask)

        val out = when (node.type.category) {
            VisualEffectCategory.BLUR -> {
                val blurred = BlurEngine.applyBlurEffect(source, node.type, node.params)
                val blended = if (node.blendMode != LayerBlendMode.NORMAL || opacity < 0.995f || maskAlpha != null) {
                    val mixed = BlendModeRenderer.blendEffectedLayer(
                        base = source,
                        effected = blurred,
                        blendMode = node.blendMode,
                        opacity = opacity,
                        maskAlpha = maskAlpha
                    )
                    if (blurred !== source && !blurred.isRecycled) blurred.recycle()
                    mixed
                } else {
                    blurred
                }
                blended
            }

            VisualEffectCategory.LIGHTING -> {
                LightingEffectEngine.applyLightingEffect(
                    source = source,
                    type = node.type,
                    params = node.params,
                    blendMode = node.blendMode,
                    maskAlpha = maskAlpha
                )
            }

            VisualEffectCategory.CINEMATIC -> {
                val processed = ColorGradingEngine.applyCinematicEffect(
                    source = source,
                    type = node.type,
                    params = node.params,
                    blendMode = node.blendMode
                )
                val needsMaskOrOpacity = (node.type != VisualEffectType.DOUBLE_EXPOSURE &&
                    node.type != VisualEffectType.COLOR_TINT &&
                    node.blendMode != LayerBlendMode.NORMAL) ||
                    opacity < 0.995f ||
                    maskAlpha != null

                if (needsMaskOrOpacity) {
                    val blendToUse = if (node.type == VisualEffectType.DOUBLE_EXPOSURE || node.type == VisualEffectType.COLOR_TINT) {
                        LayerBlendMode.NORMAL
                    } else {
                        node.blendMode
                    }
                    val mixed = BlendModeRenderer.blendEffectedLayer(
                        base = source,
                        effected = processed,
                        blendMode = blendToUse,
                        opacity = opacity,
                        maskAlpha = maskAlpha
                    )
                    if (processed !== source && !processed.isRecycled) processed.recycle()
                    mixed
                } else {
                    processed
                }
            }
        }

        if (preserveSourceAlpha && node.type.category == VisualEffectCategory.LIGHTING && node.type != VisualEffectType.NEON_GLOW) {
            clipToSourceAlpha(out, source)
        }
        return out
    }

    /**
     * Generates a crisp small thumbnail showing a live preview of [type] on the user's photo.
     */
    fun generateEffectThumbnail(previewBitmap: Bitmap, type: VisualEffectType): Bitmap {
        val targetSide = 128
        val scale = min(1f, targetSide.toFloat() / max(previewBitmap.width, previewBitmap.height).toFloat())
        val tw = (previewBitmap.width * scale).roundToInt().coerceAtLeast(32)
        val th = (previewBitmap.height * scale).roundToInt().coerceAtLeast(32)
        val tiny = Bitmap.createScaledBitmap(previewBitmap, tw, th, true)
        val sampleNode = AppliedEffectNode(
            id = "thumb_${type.name}",
            type = type,
            params = type.defaultParams().let { p ->
                // Exaggerate slightly on tiny 128px preview so thumbnail clearly conveys each FX character
                when (type) {
                    VisualEffectType.GAUSSIAN_BLUR -> p.copy(radius = 58f, intensity = 85f)
                    VisualEffectType.MOTION_BLUR, VisualEffectType.DIRECTIONAL_BLUR -> p.copy(distance = 64f, strength = 85f)
                    VisualEffectType.RADIAL_BLUR, VisualEffectType.ZOOM_BLUR -> p.copy(strength = 85f, intensity = 85f, distance = 60f)
                    VisualEffectType.VIGNETTE -> p.copy(strength = 88f, radius = 44f)
                    else -> p.copy(intensity = 82f)
                }
            }
        )
        val out = applySingleEffect(tiny, sampleNode)
        if (tiny !== out && !tiny.isRecycled) tiny.recycle()
        return out
    }

    private fun clipToSourceAlpha(target: Bitmap, alphaSource: Bitmap) {
        val total = min(target.width * target.height, alphaSource.width * alphaSource.height)
        val dstPix = IntArray(total)
        val srcPix = IntArray(total)
        target.getPixels(dstPix, 0, target.width, 0, 0, target.width, target.height)
        alphaSource.getPixels(srcPix, 0, alphaSource.width, 0, 0, alphaSource.width, alphaSource.height)
        for (i in 0 until total) {
            val sa = (srcPix[i] ushr 24) and 0xFF
            if (sa == 0) {
                dstPix[i] = 0
            } else if (sa < 255) {
                val da = (dstPix[i] ushr 24) and 0xFF
                val combinedA = ((da * sa) / 255).coerceIn(0, 255)
                dstPix[i] = (combinedA shl 24) or (dstPix[i] and 0x00FFFFFF)
            }
        }
        target.setPixels(dstPix, 0, target.width, 0, 0, target.width, target.height)
    }

    private fun buildStackCacheKey(
        source: Bitmap,
        activeNodes: List<AppliedEffectNode>,
        preserveSourceAlpha: Boolean
    ): String {
        val cx = source.width / 2
        val cy = source.height / 2
        val centerSample = if (source.width > 0 && source.height > 0) source.getPixel(cx, cy) else 0
        val cornerSample = if (source.width > 2 && source.height > 2) source.getPixel(1, 1) else 0
        return "${source.width}x${source.height}_${centerSample}_${cornerSample}_${preserveSourceAlpha}_${activeNodes.hashCode()}"
    }
}
