package com.example

import android.graphics.Color
import com.example.data.StickerCatalog
import com.example.engine.EditorHistoryManager
import com.example.engine.EditorSessionManager
import com.example.engine.ImageTransformManager
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.CropAspectRatio
import com.example.model.EditorLayerItem
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.EffectsState
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.NormalizedRect
import com.example.model.StickerOverlayLayer
import com.example.model.TextAlignOption
import com.example.model.TextOverlayLayer
import com.example.model.TransformState
import com.example.ui.editor.EditorActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorEngineUnitTest {

    @Test
    fun historyManager_sharedUndoRedoAcrossAllTools_worksCorrectly() {
        val history = EditorHistoryManager(maxHistory = 20)
        val s0 = EditorSnapshot()
        val sCrop = s0.copy(
            transform = TransformState(
                rotationDegrees = 90,
                flipHorizontal = true,
                cropRect = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f),
                aspectRatio = CropAspectRatio.RATIO_1_1
            )
        )
        val sAdj = sCrop.copy(adjustments = AdjustmentState(brightness = 25f, contrast = 15f))
        val sFilter = sAdj.copy(filter = FilterState(preset = FilterPreset.WARM, intensity = 80f))
        val textLayer = TextOverlayLayer(id = "t1", text = "Pixora", colorInt = Color.WHITE)
        val stickerLayer = StickerOverlayLayer(
            id = "st1",
            drawableRes = R.drawable.sticker_sparkle,
            labelRes = R.string.sticker_sparkle
        )
        val sOverlay = sFilter.copy(
            textLayers = listOf(textLayer),
            stickerLayers = listOf(stickerLayer),
            overlayOrder = listOf("t1", "st1")
        )

        assertFalse(history.canUndo())
        assertFalse(history.canRedo())

        history.recordState(s0, sCrop)
        history.recordState(sCrop, sAdj)
        history.recordState(sAdj, sFilter)
        history.recordState(sFilter, sOverlay)

        assertTrue(history.canUndo())
        assertEquals(sFilter, history.undo(sOverlay))
        assertEquals(sAdj, history.undo(sFilter))
        assertEquals(sCrop, history.undo(sAdj))
        assertEquals(s0, history.undo(sCrop))
        assertNull(history.undo(s0))

        assertTrue(history.canRedo())
        assertEquals(sCrop, history.redo(s0))
        assertEquals(sAdj, history.redo(sCrop))
        assertEquals(sFilter, history.redo(sAdj))
        assertEquals(sOverlay, history.redo(sFilter))
        assertFalse(history.canRedo())
    }

    @Test
    fun historyManager_clearsRedoBranchOnNewEdit() {
        val history = EditorHistoryManager(maxHistory = 10)
        val s0 = EditorSnapshot()
        val s1 = s0.copy(adjustments = AdjustmentState(brightness = 20f))
        val s2 = s1.copy(effects = EffectsState(blur = 45f))

        history.recordState(s0, s1)
        val back = history.undo(s1)!!
        assertTrue(history.canRedo())

        history.recordState(back, s2)
        assertFalse(history.canRedo())
        assertEquals(s0, history.undo(s2))
    }

    @Test
    fun adjustmentAndEffectsStates_clampValuesAndTrackChanges() {
        val base = EditorSnapshot()
        assertFalse(base.hasChanges())

        val clampedAdj = base.adjustments.withValue(AdjustmentType.BRIGHTNESS, 150f)
        assertEquals(100f, clampedAdj.brightness, 0.001f)
        val clampedSharpness = clampedAdj.withValue(AdjustmentType.SHARPNESS, -20f)
        assertEquals(0f, clampedSharpness.sharpness, 0.001f)

        val clampedEffect = base.effects.withValue(EffectType.GRAIN, 250f)
        assertEquals(100f, clampedEffect.grain, 0.001f)

        assertTrue(base.copy(adjustments = clampedAdj).hasChanges())
        assertTrue(base.copy(effects = clampedEffect).hasChanges())
        assertTrue(base.copy(filter = FilterState(FilterPreset.CINEMATIC, 50f)).hasChanges())
        assertFalse(base.copy(filter = FilterState(FilterPreset.CINEMATIC, 0f)).hasChanges())
    }

    @Test
    fun textStickerBackgroundAndLayers_buildRealLayerStack() {
        val text = TextOverlayLayer(
            id = "text_1",
            text = "Hello",
            colorInt = Color.YELLOW,
            fontSizeSp = 36f,
            isBold = true,
            isItalic = true,
            alignment = TextAlignOption.LEFT
        )
        val sticker = StickerOverlayLayer(
            id = "sticker_1",
            drawableRes = R.drawable.sticker_crown,
            labelRes = R.string.sticker_crown,
            scale = 0.30f,
            rotationDegrees = 15f
        )
        val bg = BackgroundState(
            mode = BackgroundMode.GRADIENT,
            gradientPreset = BackgroundGradientPreset.CORAL_SUNSET,
            paddingPercent = 8f
        )

        val snapshot = EditorSnapshot(
            background = bg,
            textLayers = listOf(text),
            stickerLayers = listOf(sticker),
            overlayOrder = listOf("text_1", "sticker_1")
        )

        assertTrue(snapshot.hasChanges())
        val layers = snapshot.buildOrderedLayers(width = 1920, height = 1080)
        assertEquals(4, layers.size)
        // Top-most overlay first, then text, then Main Image, then Background at bottom
        assertTrue(layers[0] is EditorLayerItem.StickerLayer)
        assertTrue(layers[1] is EditorLayerItem.TextLayer)
        assertTrue(layers[2] is EditorLayerItem.ImageLayer)
        assertTrue(layers[3] is EditorLayerItem.BackgroundLayer)
    }

    @Test
    fun transformDimensions_accountForRotationAndCrop() {
        val full = TransformState()
        assertEquals(4000 to 3000, ImageTransformManager.computeOutputDimensions(4000, 3000, full))

        val rot90 = TransformState(rotationDegrees = 90)
        assertEquals(3000 to 4000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot90))

        val rot180 = TransformState(rotationDegrees = 180)
        assertEquals(4000 to 3000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot180))

        val rot270CropHalf = TransformState(
            rotationDegrees = 270,
            cropRect = NormalizedRect(left = 0.25f, top = 0.25f, right = 0.75f, bottom = 0.75f)
        )
        assertEquals(1500 to 2000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot270CropHalf))
    }

    @Test
    fun stickerCatalog_andToolMapper_provideExpectedAssets() {
        assertEquals(12, StickerCatalog.getStickers().size)
        assertTrue(StickerCatalog.getTextColors().size >= 6)
        assertTrue(StickerCatalog.getSolidBackgroundColors().size >= 6)

        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("crop"))
        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("resize"))
        assertEquals(EditorToolType.ADJUST, EditorActivity.mapToEditorTool("enhance"))
        assertEquals(EditorToolType.FILTERS, EditorActivity.mapToEditorTool("filters"))
        assertEquals(EditorToolType.EFFECTS, EditorActivity.mapToEditorTool("effects"))
        assertEquals(EditorToolType.BLUR, EditorActivity.mapToEditorTool("blur_bg"))
        assertEquals(EditorToolType.TEXT, EditorActivity.mapToEditorTool("text"))
        assertEquals(EditorToolType.STICKERS, EditorActivity.mapToEditorTool("stickers"))
        assertEquals(EditorToolType.BACKGROUND, EditorActivity.mapToEditorTool("remove_bg"))
        assertEquals(EditorToolType.LAYERS, EditorActivity.mapToEditorTool("layers"))
        assertNull(EditorSessionManager.getActiveDocument())
    }
}
