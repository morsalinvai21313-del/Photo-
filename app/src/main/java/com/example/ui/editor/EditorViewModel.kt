package com.example.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.EditorHistoryManager
import com.example.engine.ImageExportManager
import com.example.engine.ImageFilterManager
import com.example.engine.ImageLoaderHelper
import com.example.engine.ImageRenderPipeline
import com.example.engine.ImageTransformManager
import com.example.model.AdjustmentType
import com.example.model.CropAspectRatio
import com.example.model.EditorSnapshot
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.ExportFormat
import com.example.model.ExportResult
import com.example.model.FilterPreset
import com.example.model.NormalizedRect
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

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data object Exporting : ExportStatus
    data class Success(val result: ExportResult) : ExportStatus
    data class Error(val message: String) : ExportStatus
}

data class EditorUiState(
    val isLoading: Boolean = false,
    val hasImage: Boolean = false,
    val loadError: String? = null,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    val originalPreviewBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val activeTool: EditorToolType? = null,
    val selectedAdjustment: AdjustmentType = AdjustmentType.BRIGHTNESS,
    val selectedEffect: EffectType = EffectType.BLUR,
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
}

class EditorViewModel : ViewModel() {

    private val historyManager = EditorHistoryManager()
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    var sourceUri: Uri? = null
        private set

    @DrawableRes
    var sourceDrawableRes: Int? = null
        private set

    private var renderJob: Job? = null
    private var filterThumbJob: Job? = null
    private var panelBaselineSnapshot: EditorSnapshot = EditorSnapshot()

    fun loadImage(
        context: Context,
        uri: Uri?,
        @DrawableRes drawableRes: Int?,
        initialTool: EditorToolType? = null
    ) {
        if (uri == null && (drawableRes == null || drawableRes == 0)) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    hasImage = false,
                    loadError = null
                )
            }
            return
        }

        sourceUri = uri
        sourceDrawableRes = drawableRes
        historyManager.clear()
        val initialSnapshot = EditorSnapshot()
        panelBaselineSnapshot = initialSnapshot

        _uiState.update {
            it.copy(
                isLoading = true,
                loadError = null,
                workingSnapshot = initialSnapshot,
                committedSnapshot = initialSnapshot,
                canUndo = false,
                canRedo = false,
                isExportedClean = true,
                activeTool = null
            )
        }

        viewModelScope.launch {
            val result = ImageLoaderHelper.loadPreview(context.applicationContext, uri, drawableRes)
            result.onSuccess { loaded ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = true,
                        loadError = null,
                        originalWidth = loaded.originalWidth,
                        originalHeight = loaded.originalHeight,
                        originalPreviewBitmap = loaded.previewBitmap,
                        renderedBitmap = loaded.previewBitmap,
                        workingSnapshot = initialSnapshot,
                        committedSnapshot = initialSnapshot
                    )
                }
                generateFilterThumbnails(loaded.previewBitmap)
                if (initialTool != null) {
                    selectTool(initialTool)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasImage = false,
                        loadError = err.message ?: "Unable to decode image"
                    )
                }
            }
        }
    }

    fun selectTool(tool: EditorToolType) {
        val state = _uiState.value
        if (!state.hasImage) return

        // Commit or revert any open panel cleanly before switching
        if (state.activeTool != null && state.activeTool != tool) {
            revertPendingWorkingStateSilently()
        }

        val currentCommitted = _uiState.value.committedSnapshot
        panelBaselineSnapshot = currentCommitted

        when (tool) {
            EditorToolType.BLUR -> {
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.EFFECTS,
                        selectedEffect = EffectType.BLUR,
                        workingSnapshot = currentCommitted
                    )
                }
            }
            EditorToolType.FLIP -> {
                // Opens the combined Rotate & Flip panel cleanly
                _uiState.update {
                    it.copy(
                        activeTool = EditorToolType.ROTATE,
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
        val state = _uiState.value
        if (state.activeTool != null) {
            closeActiveToolPanel(commit = false)
        }
        val prev = historyManager.undo(_uiState.value.committedSnapshot) ?: return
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
        val state = _uiState.value
        if (state.activeTool != null) {
            closeActiveToolPanel(commit = false)
        }
        val next = historyManager.redo(_uiState.value.committedSnapshot) ?: return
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
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    adjustments = com.example.model.AdjustmentState()
                )
            )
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
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    filter = com.example.model.FilterState()
                )
            )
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
            state.copy(
                workingSnapshot = state.workingSnapshot.copy(
                    effects = com.example.model.EffectsState()
                )
            )
        }
        scheduleRender(immediate = true)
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
                snapshot = state.committedSnapshot,
                format = format,
                quality = quality,
                rawFileName = fileName
            )
            result.onSuccess { exportResult ->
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
                    includeCrop = includeCrop
                )
            }
            _uiState.update { it.copy(renderedBitmap = rendered) }
        }
    }

    private fun generateFilterThumbnails(preview: Bitmap) {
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
        val orig = _uiState.value.originalPreviewBitmap
        if (orig != null && !orig.isRecycled) {
            orig.recycle()
        }
    }
}
