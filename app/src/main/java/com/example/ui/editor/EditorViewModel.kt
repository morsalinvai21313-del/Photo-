package com.example.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.StickerAsset
import com.example.engine.EditorHistoryManager
import com.example.engine.EditorSessionManager
import com.example.engine.ImageDecodeException
import com.example.engine.ImageExportManager
import com.example.engine.ImageFilterManager
import com.example.engine.ImageLoaderHelper
import com.example.engine.ImagePermissionException
import com.example.engine.ImageRenderPipeline
import com.example.engine.ImageTransformManager
import com.example.model.AdjustmentState
import com.example.model.AdjustmentType
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.BackgroundState
import com.example.model.CropAspectRatio
import com.example.model.EditorDocument
import com.example.model.EditorLayerItem
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.EffectsState
import com.example.model.ExportFormat
import com.example.model.ExportResult
import com.example.model.FilterPreset
import com.example.model.FilterState
import com.example.model.NormalizedRect
import com.example.model.StickerOverlayLayer
import com.example.model.TextAlignOption
import com.example.model.TextOverlayLayer
import com.example.ui.editor.adapters.FilterPreviewItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data object Exporting : ExportStatus
    data class Success(val result: ExportResult) : ExportStatus
    data class Error(val message: String) : ExportStatus
}

data class EditorUiState(
    val isLoading: Boolean = false,
    val hasImage: Boolean = false,
    val hasAlpha: Boolean = false,
    val loadError: String? = null,
    val isPermissionError: Boolean = false,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    val originalPreviewBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val activeTool: EditorToolType? = null,
    val selectedAdjustment: AdjustmentType = AdjustmentType.BRIGHTNESS,
    val selectedEffect: EffectType = EffectType.BLUR,
    val selectedOverlayLayerId: String? = null,
    val workingSnapshot: EditorSnapshot = EditorSnapshot(),
    val committedSnapshot: EditorSnapshot = EditorSnapshot(),
    val filterThumbnails: List<FilterPreviewItem> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isComparingBefore: Boolean = false,
    val isExportedClean: Boolean = true,
    val exportStatus: ExportStatus = ExportStatus.Idle
) {
    val hasUnsavedChanges: Boolean
        get() = !isExportedClean && (committedSnapshot.hasChanges() || workingSnapshot != committedSnapshot)

    fun outputDimensions(): Pair<Int, Int> {
        if (originalWidth <= 0 || originalHeight <= 0) return 0 to 0
        return ImageTransformManager.computeOutputDimensions(
            originalWidth = originalWidth,
            originalHeight = originalHeight,
            transform = committedSnapshot.transform
        )
    }

    fun selectedTextLayer(): TextOverlayLayer? = workingSnapshot.findTextLayer(selectedOverlayLayerId)
    fun selectedStickerLayer(): StickerOverlayLayer? = workingSnapshot.findStickerLayer(selectedOverlayLayerId)
}

class EditorViewModel : ViewModel() {

    private var historyManager = EditorHistoryManager()
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    var sourceUri: Uri? = null
        private set

    @DrawableRes
    var sourceDrawableRes: Int? = null
        private set

    var cachedSourceFilePath: String? = null
        private set

    private var renderJob: Job? = null
    private var filterThumbJob: Job? = null
    private var panelBaselineSnapshot: EditorSnapshot = EditorSnapshot()
    private var directDragBaselineSnapshot: EditorSnapshot? = null

    fun initializeSession(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        initialTool: EditorToolType? = null
    ) {
        val activeDoc = EditorSessionManager.getActiveDocument()

        // If launched from a tool shortcut without specifying a new photo, reuse the active session document
        if (uri == null && (drawableRes == null || drawableRes == 0)) {
            if (activeDoc != null && EditorSessionManager.hasActiveImage()) {
                attachExistingDocument(activeDoc, initialTool)
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = false,
                        loadError = null,
                        isPermissionError = false,
                        activeTool = initialTool
                    )
                }
            }
            return
        }

        // If the exact same source is already loaded in active session, restore without wiping edits
        if (activeDoc != null && EditorSessionManager.hasActiveImage() && activeDoc.matchesSource(uri, drawableRes)) {
            attachExistingDocument(activeDoc, initialTool)
            return
        }

        loadNewImage(context, uri, drawableRes, initialTool)
    }

    fun loadNewImage(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        initialTool: EditorToolType? = null
    ) {
        if (uri == null && (drawableRes == null || drawableRes == 0)) return

        sourceUri = uri
        sourceDrawableRes = drawableRes
        cachedSourceFilePath = null

        _uiState.update {
            it.copy(
                isLoading = true,
                loadError = null,
                isPermissionError = false,
                activeTool = null
            )
        }

        viewModelScope.launch {
            val result = ImageLoaderHelper.loadPreview(context.applicationContext, uri, drawableRes)
            result.onSuccess { loaded ->
                val doc = EditorSessionManager.startNewDocument(
                    sourceUri = uri,
                    sourceDrawableRes = drawableRes,
                    cachedSourceFilePath = loaded.cachedSourceFilePath,
                    originalWidth = loaded.originalWidth,
                    originalHeight = loaded.originalHeight,
                    hasAlpha = loaded.hasAlpha,
                    previewBitmap = loaded.previewBitmap
                )
                cachedSourceFilePath = doc.cachedSourceFilePath
                historyManager = doc.historyManager
                panelBaselineSnapshot = doc.snapshot

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = true,
                        hasAlpha = doc.hasAlpha,
                        loadError = null,
                        isPermissionError = false,
                        originalWidth = doc.originalWidth,
                        originalHeight = doc.originalHeight,
                        originalPreviewBitmap = doc.originalPreviewBitmap,
                        renderedBitmap = doc.originalPreviewBitmap,
                        workingSnapshot = doc.snapshot,
                        committedSnapshot = doc.snapshot,
                        selectedOverlayLayerId = null,
                        canUndo = false,
                        canRedo = false,
                        isExportedClean = true
                    )
                }
                generateFilterThumbnails(loaded.previewBitmap)
                if (initialTool != null) {
                    selectTool(initialTool)
                }
            }.onFailure { err ->
                val isPerm = err is ImagePermissionException || err is SecurityException
                val msg = err.message ?: context.getString(R.string.editor_load_failed)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = false,
                        loadError = msg,
                        isPermissionError = isPerm
                    )
                }
            }
        }
    }

    private fun attachExistingDocument(doc: EditorDocument, initialTool: EditorToolType?) {
        sourceUri = doc.sourceUri
        sourceDrawableRes = doc.sourceDrawableRes
        cachedSourceFilePath = doc.cachedSourceFilePath
        historyManager = doc.historyManager
        panelBaselineSnapshot = doc.snapshot

        val origBmp = doc.originalPreviewBitmap ?: return
        _uiState.update {
            it.copy(
                isLoading = false,
                hasImage = true,
                hasAlpha = doc.hasAlpha,
                loadError = null,
                isPermissionError = false,
                originalWidth = doc.originalWidth,
                originalHeight = doc.originalHeight,
                originalPreviewBitmap = origBmp,
                workingSnapshot = doc.snapshot,
                committedSnapshot = doc.snapshot,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = doc.isExportedClean
            )
        }
        generateFilterThumbnails(origBmp)
        scheduleRender(immediate = true)
        if (initialTool != null) {
            selectTool(initialTool)
        }
    }

    fun selectTool(tool: EditorToolType) {
        val state = _uiState.value
        if (state.activeTool != null && state.activeTool != tool) {
            revertPendingWorkingStateSilently()
        }

        val currentCommitted = _uiState.value.committedSnapshot
        panelBaselineSnapshot = currentCommitted

        when (tool) {
            EditorToolType.BLUR -> {
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.BLUR,
                        selectedEffect = EffectType.BLUR,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.CROP -> {
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.CROP,
                        workingSnapshot = currentCommitted
                    )
                }
                scheduleRender(immediate = true)
            }
            EditorToolType.TEXT -> {
                val firstTextId = currentCommitted.textLayers.lastOrNull()?.id
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.TEXT,
                        selectedOverlayLayerId = firstTextId,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.STICKERS -> {
                val firstStickerId = currentCommitted.stickerLayers.lastOrNull()?.id
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.STICKERS,
                        selectedOverlayLayerId = firstStickerId,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            else -> {
                _uiState.update {
                    it.copy(
                        activeTool = tool,
                        workingSnapshot = currentCommitted
                    )
                }
            }
        }
    }

    fun closeActiveToolPanel(commit: Boolean) {
        val state = _uiState.value
        val active = state.activeTool ?: return

        if (commit) {
            val updated = state.workingSnapshot
            if (updated != panelBaselineSnapshot) {
                historyManager.recordState(panelBaselineSnapshot, updated)
                EditorSessionManager.updateActiveSnapshot(updated, markDirty = true)
            }
            _uiState.update {
                it.copy(
                    activeTool = null,
                    committedSnapshot = updated,
                    workingSnapshot = updated,
                    canUndo = historyManager.canUndo(),
                    canRedo = historyManager.canRedo(),
                    isExportedClean = if (updated != panelBaselineSnapshot) false else it.isExportedClean
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    activeTool = null,
                    workingSnapshot = panelBaselineSnapshot,
                    committedSnapshot = panelBaselineSnapshot
                )
            }
        }

        if (active == EditorToolType.CROP || !commit) {
            scheduleRender(immediate = true)
        }
    }

    private fun revertPendingWorkingStateSilently() {
        val active = _uiState.value.activeTool
        _uiState.update {
            it.copy(
                activeTool = null,
                workingSnapshot = panelBaselineSnapshot,
                committedSnapshot = panelBaselineSnapshot
            )
        }
        if (active == EditorToolType.CROP) {
            scheduleRender(immediate = true)
        }
    }

    // --- Undo / Redo ---

    fun undo() {
        if (_uiState.value.activeTool != null) {
            closeActiveToolPanel(commit = false)
        }
        val prev = historyManager.undo(_uiState.value.committedSnapshot) ?: return
        EditorSessionManager.updateActiveSnapshot(prev, markDirty = prev.hasChanges())
        _uiState.update {
            it.copy(
                committedSnapshot = prev,
                workingSnapshot = prev,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = !prev.hasChanges()
            )
        }
        scheduleRender(immediate = true)
    }

    fun redo() {
        if (_uiState.value.activeTool != null) {
            closeActiveToolPanel(commit = false)
        }
        val next = historyManager.redo(_uiState.value.committedSnapshot) ?: return
        EditorSessionManager.updateActiveSnapshot(next, markDirty = true)
        _uiState.update {
            it.copy(
                committedSnapshot = next,
                workingSnapshot = next,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = false
            )
        }
        scheduleRender(immediate = true)
    }

    fun resetAllEdits() {
        val current = _uiState.value.committedSnapshot
        val clean = EditorSnapshot()
        if (current != clean) {
            historyManager.recordState(current, clean)
            EditorSessionManager.updateActiveSnapshot(clean, markDirty = false)
        }
        panelBaselineSnapshot = clean
        _uiState.update {
            it.copy(
                activeTool = null,
                selectedOverlayLayerId = null,
                committedSnapshot = clean,
                workingSnapshot = clean,
                canUndo = historyManager.canUndo(),
                canRedo = historyManager.canRedo(),
                isExportedClean = true
            )
        }
        scheduleRender(immediate = true)
    }

    fun setComparingBefore(comparing: Boolean) {
        _uiState.update { it.copy(isComparingBefore = comparing) }
    }

    // --- Adjustments ---

    fun selectAdjustmentType(type: AdjustmentType) {
        _uiState.update { it.copy(selectedAdjustment = type) }
    }

    fun updateAdjustmentValue(value: Float) {
        val type = _uiState.value.selectedAdjustment
        _uiState.update { state ->
            val nextAdj = state.workingSnapshot.adjustments.withValue(type, value)
            state.copy(workingSnapshot = state.workingSnapshot.copy(adjustments = nextAdj))
        }
        scheduleRender(immediate = false)
    }

    fun resetCurrentAdjustment() {
        val type = _uiState.value.selectedAdjustment
        updateAdjustmentValue(type.defaultValue)
    }

    fun resetAllAdjustments() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(adjustments = AdjustmentState()))
        }
        scheduleRender(immediate = true)
    }

    // --- Crop & Straighten ---

    fun selectCropAspectRatio(ratio: CropAspectRatio) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(aspectRatio = ratio)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
    }

    fun updateCropRect(rect: NormalizedRect) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(cropRect = rect)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
    }

    fun updateStraightenDegrees(degrees: Float) {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                straightenDegrees = degrees.coerceIn(-45f, 45f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = false)
    }

    fun resetCropAndStraighten() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                straightenDegrees = 0f,
                cropRect = NormalizedRect(),
                aspectRatio = CropAspectRatio.FREE
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    // --- Rotate & Flip ---

    fun rotateBy(deltaDegrees: Int) {
        _uiState.update { state ->
            val currentRot = state.workingSnapshot.transform.rotationDegrees
            val nextRot = ((currentRot + deltaDegrees) % 360 + 360) % 360
            val nextTransform = state.workingSnapshot.transform.copy(rotationDegrees = nextRot)
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun toggleFlipHorizontal() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                flipHorizontal = !state.workingSnapshot.transform.flipHorizontal
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun toggleFlipVertical() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                flipVertical = !state.workingSnapshot.transform.flipVertical
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    fun resetOrientation() {
        _uiState.update { state ->
            val nextTransform = state.workingSnapshot.transform.copy(
                rotationDegrees = 0,
                flipHorizontal = false,
                flipVertical = false
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(transform = nextTransform))
        }
        scheduleRender(immediate = true)
    }

    // --- Filters ---

    fun selectFilterPreset(preset: FilterPreset) {
        _uiState.update { state ->
            val currentIntensity = if (preset == FilterPreset.ORIGINAL) 100f
            else if (state.workingSnapshot.filter.intensity <= 0f) 100f
            else state.workingSnapshot.filter.intensity

            val nextFilter = state.workingSnapshot.filter.copy(
                preset = preset,
                intensity = currentIntensity
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = nextFilter))
        }
        scheduleRender(immediate = true)
    }

    fun updateFilterIntensity(intensity: Float) {
        _uiState.update { state ->
            val nextFilter = state.workingSnapshot.filter.copy(
                intensity = intensity.coerceIn(0f, 100f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = nextFilter))
        }
        scheduleRender(immediate = false)
    }

    fun resetFilters() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(filter = FilterState()))
        }
        scheduleRender(immediate = true)
    }

    // --- Effects ---

    fun selectEffectType(type: EffectType) {
        _uiState.update { it.copy(selectedEffect = type) }
    }

    fun updateEffectIntensity(value: Float) {
        val type = _uiState.value.selectedEffect
        _uiState.update { state ->
            val nextEffects = state.workingSnapshot.effects.withValue(type, value)
            state.copy(workingSnapshot = state.workingSnapshot.copy(effects = nextEffects))
        }
        scheduleRender(immediate = false)
    }

    fun resetAllEffects() {
        _uiState.update { state ->
            state.copy(workingSnapshot = state.workingSnapshot.copy(effects = EffectsState()))
        }
        scheduleRender(immediate = true)
    }

    // --- Text Overlays ---

    fun addTextLayer(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val newLayer = TextOverlayLayer(
            id = "text_${UUID.randomUUID()}",
            text = trimmed
        )
        _uiState.update { state ->
            val nextTexts = state.workingSnapshot.textLayers + newLayer
            val nextOrder = state.workingSnapshot.overlayOrder + newLayer.id
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                workingSnapshot = state.workingSnapshot.copy(
                    textLayers = nextTexts,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    fun updateSelectedTextContent(newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        updateSelectedText { it.copy(text = trimmed) }
    }

    fun updateSelectedTextColor(colorInt: Int) = updateSelectedText { it.copy(colorInt = colorInt) }
    fun updateSelectedTextSize(sizeSp: Float) = updateSelectedText { it.copy(fontSizeSp = sizeSp.coerceIn(14f, 72f)) }
    fun toggleSelectedTextBold() = updateSelectedText { it.copy(isBold = !it.isBold) }
    fun toggleSelectedTextItalic() = updateSelectedText { it.copy(isItalic = !it.isItalic) }
    fun updateSelectedTextAlignment(align: TextAlignOption) = updateSelectedText { it.copy(alignment = align) }

    fun deleteSelectedText() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextTexts = state.workingSnapshot.textLayers.filterNot { it.id == targetId }
            val nextOrder = state.workingSnapshot.overlayOrder.filterNot { it == targetId }
            state.copy(
                selectedOverlayLayerId = nextTexts.lastOrNull()?.id,
                workingSnapshot = state.workingSnapshot.copy(
                    textLayers = nextTexts,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    private inline fun updateSelectedText(transform: (TextOverlayLayer) -> TextOverlayLayer) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextTexts = state.workingSnapshot.textLayers.map {
                if (it.id == targetId) transform(it) else it
            }
            state.copy(workingSnapshot = state.workingSnapshot.copy(textLayers = nextTexts))
        }
    }

    // --- Stickers ---

    fun addSticker(asset: StickerAsset) {
        val newLayer = StickerOverlayLayer(
            id = "sticker_${UUID.randomUUID()}",
            drawableRes = asset.drawableRes,
            labelRes = asset.labelRes
        )
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers + newLayer
            val nextOrder = state.workingSnapshot.overlayOrder + newLayer.id
            state.copy(
                selectedOverlayLayerId = newLayer.id,
                workingSnapshot = state.workingSnapshot.copy(
                    stickerLayers = nextStickers,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    fun updateSelectedStickerScale(percent: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        val scale = (percent / 100f).coerceIn(0.08f, 0.60f)
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(scale = scale) else it
            }
            state.copy(workingSnapshot = state.workingSnapshot.copy(stickerLayers = nextStickers))
        }
    }

    fun updateSelectedStickerRotation(degrees: Float) {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        val clamped = degrees.coerceIn(-180f, 180f)
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers.map {
                if (it.id == targetId) it.copy(rotationDegrees = clamped) else it
            }
            state.copy(workingSnapshot = state.workingSnapshot.copy(stickerLayers = nextStickers))
        }
    }

    fun deleteSelectedSticker() {
        val targetId = _uiState.value.selectedOverlayLayerId ?: return
        _uiState.update { state ->
            val nextStickers = state.workingSnapshot.stickerLayers.filterNot { it.id == targetId }
            val nextOrder = state.workingSnapshot.overlayOrder.filterNot { it == targetId }
            state.copy(
                selectedOverlayLayerId = nextStickers.lastOrNull()?.id,
                workingSnapshot = state.workingSnapshot.copy(
                    stickerLayers = nextStickers,
                    overlayOrder = nextOrder
                )
            )
        }
    }

    // --- Canvas Direct Overlay Interaction ---

    fun selectOverlayLayer(layerId: String) {
        if (_uiState.value.activeTool == null) {
            directDragBaselineSnapshot = _uiState.value.committedSnapshot
        }
        _uiState.update { it.copy(selectedOverlayLayerId = layerId) }
    }

    fun moveOverlayLayer(layerId: String, normX: Float, normY: Float) {
        _uiState.update { state ->
            val snap = state.workingSnapshot
            val nextTexts = snap.textLayers.map {
                if (it.id == layerId) it.copy(x = normX, y = normY) else it
            }
            val nextStickers = snap.stickerLayers.map {
                if (it.id == layerId) it.copy(x = normX, y = normY) else it
            }
            state.copy(
                workingSnapshot = snap.copy(
                    textLayers = nextTexts,
                    stickerLayers = nextStickers
                )
            )
        }
    }

    fun finishOverlayDrag() {
        val state = _uiState.value
        // Only record immediately if user dragged directly on canvas with no panel open
        if (state.activeTool == null) {
            val base = directDragBaselineSnapshot ?: state.committedSnapshot
            val updated = state.workingSnapshot
            if (updated != base) {
                historyManager.recordState(base, updated)
                EditorSessionManager.updateActiveSnapshot(updated, markDirty = true)
                _uiState.update {
                    it.copy(
                        committedSnapshot = updated,
                        canUndo = historyManager.canUndo(),
                        canRedo = historyManager.canRedo(),
                        isExportedClean = false
                    )
                }
            }
            directDragBaselineSnapshot = null
        }
    }

    // --- Background ---

    fun setBackgroundNone() {
        _uiState.update { state ->
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    background = BackgroundState(mode = BackgroundMode.NONE, paddingPercent = 0f)
                )
            )
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundSolid(colorInt: Int) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
            val nextBg = currentBg.copy(
                mode = BackgroundMode.SOLID,
                solidColor = colorInt,
                paddingPercent = pad,
                isVisible = true
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundGradient(preset: BackgroundGradientPreset) {
        _uiState.update { state ->
            val currentBg = state.workingSnapshot.background
            val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
            val nextBg = currentBg.copy(
                mode = BackgroundMode.GRADIENT,
                gradientPreset = preset,
                paddingPercent = pad,
                isVisible = true
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = true)
    }

    fun setBackgroundImageUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val cached = ImageLoaderHelper.cacheBackgroundUri(context.applicationContext, uri)
            cached.onSuccess { path ->
                _uiState.update { state ->
                    val currentBg = state.workingSnapshot.background
                    val pad = if (!state.hasAlpha && currentBg.paddingPercent < 1f) 8f else currentBg.paddingPercent
                    val nextBg = currentBg.copy(
                        mode = BackgroundMode.IMAGE,
                        imageUriString = uri.toString(),
                        cachedImagePath = path,
                        paddingPercent = pad,
                        isVisible = true
                    )
                    state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
                }
                scheduleRender(immediate = true)
            }
        }
    }

    fun updateBackgroundPadding(percent: Float) {
        _uiState.update { state ->
            val nextBg = state.workingSnapshot.background.copy(
                paddingPercent = percent.coerceIn(0f, 25f)
            )
            state.copy(workingSnapshot = state.workingSnapshot.copy(background = nextBg))
        }
        scheduleRender(immediate = false)
    }

    // --- Layers Panel ---

    fun selectLayerFromPanel(item: EditorLayerItem) {
        _uiState.update { it.copy(selectedOverlayLayerId = item.id) }
    }

    fun toggleLayerVisibility(item: EditorLayerItem) {
        var needsBitmapRerender = false
        _uiState.update { state ->
            val snap = state.workingSnapshot
            val nextSnap = when (item) {
                is EditorLayerItem.ImageLayer -> {
                    needsBitmapRerender = true
                    snap.copy(imageLayerVisible = !snap.imageLayerVisible)
                }
                is EditorLayerItem.BackgroundLayer -> {
                    needsBitmapRerender = true
                    snap.copy(background = snap.background.copy(isVisible = !snap.background.isVisible))
                }
                is EditorLayerItem.TextLayer -> {
                    snap.copy(
                        textLayers = snap.textLayers.map {
                            if (it.id == item.id) it.copy(isVisible = !it.isVisible) else it
                        }
                    )
                }
                is EditorLayerItem.StickerLayer -> {
                    snap.copy(
                        stickerLayers = snap.stickerLayers.map {
                            if (it.id == item.id) it.copy(isVisible = !it.isVisible) else it
                        }
                    )
                }
            }
            state.copy(workingSnapshot = nextSnap)
        }
        if (needsBitmapRerender) {
            scheduleRender(immediate = true)
        }
    }

    fun moveLayerOrder(layerId: String, moveUpInList: Boolean) {
        _uiState.update { state ->
            val snap = state.workingSnapshot
            val order = snap.overlayOrder.toMutableList()
            val idx = order.indexOf(layerId)
            if (idx == -1) return@update state

            // In LayerAdapter, top-most is displayed first (reversed order)
            val targetIdx = if (moveUpInList) idx + 1 else idx - 1
            if (targetIdx !in order.indices) return@update state

            val swapped = order[targetIdx]
            order[targetIdx] = order[idx]
            order[idx] = swapped
            state.copy(workingSnapshot = snap.copy(overlayOrder = order))
        }
    }

    fun deleteLayer(item: EditorLayerItem) {
        var needsBitmapRerender = false
        _uiState.update { state ->
            val snap = state.workingSnapshot
            val nextSnap = when (item) {
                is EditorLayerItem.ImageLayer -> snap // Main photo layer is protected
                is EditorLayerItem.BackgroundLayer -> {
                    needsBitmapRerender = true
                    snap.copy(background = BackgroundState(mode = BackgroundMode.NONE))
                }
                is EditorLayerItem.TextLayer -> {
                    snap.copy(
                        textLayers = snap.textLayers.filterNot { it.id == item.id },
                        overlayOrder = snap.overlayOrder.filterNot { it == item.id }
                    )
                }
                is EditorLayerItem.StickerLayer -> {
                    snap.copy(
                        stickerLayers = snap.stickerLayers.filterNot { it.id == item.id },
                        overlayOrder = snap.overlayOrder.filterNot { it == item.id }
                    )
                }
            }
            val nextSel = if (state.selectedOverlayLayerId == item.id) null else state.selectedOverlayLayerId
            state.copy(workingSnapshot = nextSnap, selectedOverlayLayerId = nextSel)
        }
        if (needsBitmapRerender) {
            scheduleRender(immediate = true)
        }
    }

    // --- Export ---

    fun exportFullResolution(
        context: Context,
        format: ExportFormat,
        quality: Int,
        fileName: String
    ) {
        if (_uiState.value.activeTool != null) {
            closeActiveToolPanel(commit = true)
        }
        val state = _uiState.value
        if (!state.hasImage) return

        _uiState.update { it.copy(exportStatus = ExportStatus.Exporting) }
        viewModelScope.launch {
            val result = ImageExportManager.exportFullResolution(
                context = context.applicationContext,
                sourceUri = sourceUri,
                sourceDrawableRes = sourceDrawableRes,
                cachedSourceFilePath = cachedSourceFilePath,
                snapshot = state.committedSnapshot,
                format = format,
                quality = quality,
                rawFileName = fileName
            )
            result.onSuccess { exportResult ->
                EditorSessionManager.markExportedClean()
                _uiState.update {
                    it.copy(
                        isExportedClean = true,
                        exportStatus = ExportStatus.Success(exportResult)
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        exportStatus = ExportStatus.Error(err.message ?: "Unknown export error")
                    )
                }
            }
        }
    }

    fun resetExportStatus() {
        _uiState.update { it.copy(exportStatus = ExportStatus.Idle) }
    }

    // --- Internal Rendering ---

    private fun scheduleRender(immediate: Boolean) {
        val source = _uiState.value.originalPreviewBitmap ?: return
        if (source.isRecycled) return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (!immediate) {
                delay(24)
            }
            val currentState = _uiState.value
            val snapshotToRender = currentState.workingSnapshot
            val includeCrop = currentState.activeTool != EditorToolType.CROP

            val rendered = withContext(Dispatchers.Default) {
                ImageRenderPipeline.render(
                    source = source,
                    snapshot = snapshotToRender,
                    includeCrop = includeCrop,
                    context = null,
                    includeOverlays = false
                )
            }
            _uiState.update { it.copy(renderedBitmap = rendered) }
        }
    }

    private fun generateFilterThumbnails(preview: Bitmap) {
        if (preview.isRecycled) return
        filterThumbJob?.cancel()
        filterThumbJob = viewModelScope.launch(Dispatchers.Default) {
            val thumbs = FilterPreset.entries.map { preset ->
                FilterPreviewItem(
                    preset = preset,
                    thumbnail = ImageFilterManager.generateThumbnail(preview, preset)
                )
            }
            _uiState.update { it.copy(filterThumbnails = thumbs) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
        filterThumbJob?.cancel()
        _uiState.value.filterThumbnails.forEach { item ->
            val thumb = item.thumbnail
            if (thumb != null && !thumb.isRecycled) {
                thumb.recycle()
            }
        }
        // Keep EditorSessionManager's originalPreviewBitmap alive across activity transitions
    }
}
