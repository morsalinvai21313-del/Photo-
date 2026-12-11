package com.example.engine

import android.graphics.Bitmap
import com.example.model.EditorSnapshot

object ImageRenderPipeline {

    fun render(
        source: Bitmap,
        snapshot: EditorSnapshot,
        includeCrop: Boolean = true
    ): Bitmap {
        val transformed = if (includeCrop) {
            ImageTransformManager.applyTransform(source, snapshot.transform)
        } else {
            ImageTransformManager.applyOrientation(source, snapshot.transform)
        }

        val filterMatrix = ImageFilterManager.buildFilterColorMatrix(snapshot.filter)
        val combinedVignette = maxOf(snapshot.adjustments.vignette, snapshot.effects.vignette)

        val needsColorOrAdjPass = !snapshot.adjustments.isDefault() ||
            filterMatrix != null ||
            combinedVignette > 0.5f

        val adjusted = if (needsColorOrAdjPass) {
            val out = ImageAdjustmentManager.applyAdjustments(
                source = transformed,
                adj = snapshot.adjustments,
                extraColorMatrix = filterMatrix,
                totalVignette = combinedVignette
            )
            if (transformed !== source && transformed !== out) transformed.recycle()
            out
        } else {
            transformed
        }

        val finalBitmap = if (snapshot.effects.blur > 0.5f ||
            snapshot.effects.softGlow > 0.5f ||
            snapshot.effects.grain > 0.5f
        ) {
            val effected = ImageEffectsManager.applyEffects(adjusted, snapshot.effects)
            if (adjusted !== source && adjusted !== effected) adjusted.recycle()
            effected
        } else {
            adjusted
        }

        return if (finalBitmap === source) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            finalBitmap
        }
    }
}
