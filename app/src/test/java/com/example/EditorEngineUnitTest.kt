package com.example

import com.example.engine.EditorHistoryManager
import com.example.engine.ImageTransformManager
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.EffectsState
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.NormalizedRect
import com.example.model.TransformState
import com.example.ui.editor.EditorActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorEngineUnitTest {

    @Test
    fun historyManager_undoRedoAndBranchClear_workCorrectly() {
        val history = EditorHistoryManager(maxHistory = 10)
        val s0 = EditorSnapshot()
        val s1 = s0.copy(adjustments = AdjustmentState(brightness = 25f))
        val s2 = s1.copy(filter = FilterState(preset = FilterPreset.WARM, intensity = 80f))
        val s3 = s0.copy(effects = EffectsState(blur = 40f))

        assertFalse(history.canUndo())
        assertFalse(history.canRedo())

        // No-op snapshot shouldn't push
        history.recordState(s0, s0)
        assertFalse(history.canUndo())

        history.recordState(s0, s1)
        history.recordState(s1, s2)
        assertTrue(history.canUndo())
        assertFalse(history.canRedo())

        val undone1 = history.undo(s2)
        assertEquals(s1, undone1)
        assertTrue(history.canUndo())
        assertTrue(history.canRedo())

        val redone1 = history.redo(s1)
        assertEquals(s2, redone1)
        assertFalse(history.canRedo())

        // Undo and make a new edit: redo stack should clear
        val backToS1 = history.undo(s2)!!
        assertTrue(history.canRedo())
        history.recordState(backToS1, s3)
        assertFalse(history.canRedo())
        assertEquals(s1, history.undo(s3))
        assertEquals(s0, history.undo(s1))
        assertNull(history.undo(s0))
    }

    @Test
    fun historyManager_respectsMaxCapacity() {
        val history = EditorHistoryManager(maxHistory = 2)
        val s0 = EditorSnapshot()
        val s1 = s0.copy(adjustments = AdjustmentState(contrast = 10f))
        val s2 = s0.copy(adjustments = AdjustmentState(contrast = 20f))
        val s3 = s0.copy(adjustments = AdjustmentState(contrast = 30f))

        history.recordState(s0, s1)
        history.recordState(s1, s2)
        history.recordState(s2, s3)

        assertEquals(s2, history.undo(s3))
        assertEquals(s1, history.undo(s2))
        assertNull(history.undo(s1))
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
    fun transformDimensions_accountForRotationAndCrop() {
        val full = TransformState()
        assertEquals(4000 to 3000, ImageTransformManager.computeOutputDimensions(4000, 3000, full))

        val rot90 = TransformState(rotationDegrees = 90)
        assertEquals(3000 to 4000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot90))

        val rot270CropHalf = TransformState(
            rotationDegrees = 270,
            cropRect = NormalizedRect(left = 0.25f, top = 0.25f, right = 0.75f, bottom = 0.75f)
        )
        assertEquals(1500 to 2000, ImageTransformManager.computeOutputDimensions(4000, 3000, rot270CropHalf))
    }

    @Test
    fun editorToolMapper_mapsExpectedHomeActions() {
        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("crop"))
        assertEquals(EditorToolType.CROP, EditorActivity.mapToEditorTool("resize"))
        assertEquals(EditorToolType.ADJUST, EditorActivity.mapToEditorTool("enhance"))
        assertEquals(EditorToolType.FILTERS, EditorActivity.mapToEditorTool("filters"))
        assertEquals(EditorToolType.EFFECTS, EditorActivity.mapToEditorTool("effects"))
        assertEquals(EditorToolType.BLUR, EditorActivity.mapToEditorTool("blur_bg"))
        assertEquals(EditorToolType.TEXT, EditorActivity.mapToEditorTool("text"))
        assertEquals(EditorToolType.STICKERS, EditorActivity.mapToEditorTool("stickers"))
        assertEquals(EditorToolType.BACKGROUND, EditorActivity.mapToEditorTool("remove_bg"))
    }
}
