package com.example.ui.editor

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.data.HomeCatalog
import com.example.data.StickerCatalog
import com.example.databinding.ActivityEditorBinding
import com.example.model.AdjustmentType
import com.example.model.BackgroundGradientPreset
import com.example.model.BackgroundMode
import com.example.model.CropAspectRatio
import com.example.model.EditorToolType
import com.example.model.EffectType
import com.example.model.FilterPreset
import com.example.model.TextAlignOption
import com.example.ui.editor.adapters.AdjustmentChipAdapter
import com.example.ui.editor.adapters.ColorSwatchAdapter
import com.example.ui.editor.adapters.CropRatioAdapter
import com.example.ui.editor.adapters.EditorToolAdapter
import com.example.ui.editor.adapters.FilterAdapter
import com.example.ui.editor.adapters.LayerAdapter
import com.example.ui.editor.adapters.StickerAdapter
import com.example.ui.editor.adapters.SwatchOption
import com.example.utils.InsetsHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class EditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorBinding
    private val viewModel: EditorViewModel by viewModels()

    private lateinit var toolAdapter: EditorToolAdapter
    private lateinit var adjustmentAdapter: AdjustmentChipAdapter
    private lateinit var cropRatioAdapter: CropRatioAdapter
    private lateinit var filterAdapter: FilterAdapter
    private lateinit var textColorAdapter: ColorSwatchAdapter
    private lateinit var stickerAdapter: StickerAdapter
    private lateinit var bgSwatchAdapter: ColorSwatchAdapter
    private lateinit var layerAdapter: LayerAdapter

    private var pendingInitialTool: EditorToolType? = null
    private var suppressSliderCallbacks = false
    private var lastLoadedCropToolState = false

    private val pickMainPhotoLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            takeBestEffortPersistablePermission(uri)
            HomeCatalog.addPickedPhoto(uri.toString())
            val toolToOpen = pendingInitialTool
            pendingInitialTool = null
            viewModel.loadNewImage(this, uri = uri, drawableRes = null, initialTool = toolToOpen)
        }

    private val pickBackgroundImageLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            takeBestEffortPersistablePermission(uri)
            viewModel.setBackgroundImageUri(this, uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.editorTopToolbar,
            bottomTarget = binding.bottomDockContainer
        )

        setupTopToolbar()
        setupCanvas()
        setupBottomTools()
        setupAdjustPanel()
        setupCropPanel()
        setupRotateFlipPanel()
        setupFiltersPanel()
        setupEffectsPanel()
        setupTextPanel()
        setupStickersPanel()
        setupBackgroundPanel()
        setupLayersPanel()
        setupMoreToolsPanel()
        setupBackHandling()
        observeUiState()

        if (!viewModel.uiState.value.hasImage && !viewModel.uiState.value.isLoading) {
            handleLaunchIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent) {
        val uriString = intent.dataString ?: intent.getStringExtra(EXTRA_IMAGE_URI)
        val uri = uriString?.let { Uri.parse(it) }
        val drawableRes = intent.getIntExtra(EXTRA_DRAWABLE_RES, 0).takeIf { it != 0 }
        val toolName = intent.getStringExtra(EXTRA_INITIAL_TOOL)
        val initialTool = toolName?.let { runCatching { EditorToolType.valueOf(it) }.getOrNull() }

        pendingInitialTool = initialTool
        viewModel.initializeSession(
            context = this,
            uri = uri,
            drawableRes = drawableRes,
            initialTool = initialTool
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTopToolbar() {
        binding.btnEditorBack.setOnClickListener { handleBackAction() }
        binding.btnUndo.setOnClickListener { viewModel.undo() }
        binding.btnRedo.setOnClickListener { viewModel.redo() }

        binding.btnBeforeAfter.setOnTouchListener { view, event ->
            if (!viewModel.uiState.value.hasImage) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    viewModel.setComparingBefore(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    viewModel.setComparingBefore(false)
                    true
                }
                else -> false
            }
        }

        binding.btnZoomContainer.setOnClickListener {
            binding.editorCanvas.toggleFitOrOriginalZoom()
        }

        binding.btnExport.setOnClickListener {
            if (!viewModel.uiState.value.hasImage) {
                Snackbar.make(binding.root, R.string.editor_no_photo_title, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (viewModel.uiState.value.activeTool != null) {
                viewModel.closeActiveToolPanel(commit = true)
            }
            ExportBottomSheet(viewModel).show(supportFragmentManager, TAG_EXPORT_SHEET)
        }

        binding.btnEditorPickPhoto.setOnClickListener { launchMainPhotoPicker() }
    }

    private fun setupCanvas() {
        binding.editorCanvas.onZoomChanged = { percent, isFit ->
            binding.tvZoomBadge.text = if (isFit) {
                getString(R.string.editor_zoom_fit)
            } else {
                getString(R.string.editor_zoom_percent, percent)
            }
        }

        binding.editorCanvas.onImageBoundsUpdated = { bounds ->
            if (viewModel.uiState.value.activeTool == EditorToolType.CROP) {
                val cropRect = viewModel.uiState.value.workingSnapshot.transform.cropRect
                binding.cropOverlay.setImageBounds(bounds, cropRect)
            }
            binding.overlayCanvas.updateImageBounds(bounds)
        }

        binding.overlayCanvas.onLayerSelected = { layerId ->
            viewModel.selectOverlayLayer(layerId)
        }
        binding.overlayCanvas.onLayerMoved = { layerId, normX, normY ->
            viewModel.moveOverlayLayer(layerId, normX, normY)
        }
        binding.overlayCanvas.onLayerDragFinished = {
            viewModel.finishOverlayDrag()
        }

        binding.cropOverlay.onCropChanged = { rect ->
            viewModel.updateCropRect(rect)
        }
    }

    private fun setupBottomTools() {
        // IMPORTANT: Tool buttons NEVER launch the Gallery. They always open their own tool panel.
        toolAdapter = EditorToolAdapter(EditorToolType.entries) { tool ->
            if (!viewModel.uiState.value.hasImage && tool != EditorToolType.MORE) {
                pendingInitialTool = tool
                Snackbar.make(binding.root, R.string.editor_no_photo_title, Snackbar.LENGTH_SHORT).show()
                return@EditorToolAdapter
            }
            viewModel.selectTool(tool)
        }
        binding.rvEditorTools.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvEditorTools.adapter = toolAdapter
    }

    private fun setupAdjustPanel() {
        val p = binding.panelAdjust
        adjustmentAdapter = AdjustmentChipAdapter(AdjustmentType.entries) { type ->
            viewModel.selectAdjustmentType(type)
        }
        p.rvAdjustmentTypes.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvAdjustmentTypes.adapter = adjustmentAdapter

        p.sliderAdjustment.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateAdjustmentValue(value)
            }
        }

        p.btnResetAdjustmentSingle.setOnClickListener { viewModel.resetCurrentAdjustment() }
        p.btnResetAdjustmentsAll.setOnClickListener { viewModel.resetAllAdjustments() }
        p.btnAdjustCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnAdjustApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupCropPanel() {
        val p = binding.panelCrop
        cropRatioAdapter = CropRatioAdapter(CropAspectRatio.entries) { ratio ->
            viewModel.selectCropAspectRatio(ratio)
            val resolvedRatio = when {
                ratio == CropAspectRatio.ORIGINAL -> {
                    val bmp = viewModel.uiState.value.renderedBitmap
                    if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else null
                }
                else -> ratio.ratio
            }
            binding.cropOverlay.setAspectRatio(resolvedRatio)
        }
        p.rvCropRatios.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvCropRatios.adapter = cropRatioAdapter

        p.sliderStraighten.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateStraightenDegrees(value)
            }
        }

        p.btnCropReset.setOnClickListener {
            viewModel.resetCropAndStraighten()
            binding.cropOverlay.resetCrop()
        }
        p.btnCropCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnCropApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupRotateFlipPanel() {
        val p = binding.panelRotateFlip
        p.btnRotateLeft.setOnClickListener { viewModel.rotateBy(-90) }
        p.btnRotateRight.setOnClickListener { viewModel.rotateBy(90) }
        p.btnRotate180.setOnClickListener { viewModel.rotateBy(180) }
        p.btnFlipHorizontal.setOnClickListener { viewModel.toggleFlipHorizontal() }
        p.btnFlipVertical.setOnClickListener { viewModel.toggleFlipVertical() }
        p.btnResetOrientation.setOnClickListener { viewModel.resetOrientation() }
        p.btnRotateFlipCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnRotateFlipApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupFiltersPanel() {
        val p = binding.panelFilters
        filterAdapter = FilterAdapter { preset ->
            viewModel.selectFilterPreset(preset)
        }
        p.rvFilters.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvFilters.adapter = filterAdapter

        p.sliderFilterIntensity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateFilterIntensity(value)
            }
        }

        p.btnFilterReset.setOnClickListener { viewModel.resetFilters() }
        p.btnFiltersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnFiltersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupEffectsPanel() {
        val p = binding.panelEffects
        p.chipEffectBlur.setOnClickListener { viewModel.selectEffectType(EffectType.BLUR) }
        p.chipEffectVignette.setOnClickListener { viewModel.selectEffectType(EffectType.VIGNETTE) }
        p.chipEffectGrain.setOnClickListener { viewModel.selectEffectType(EffectType.GRAIN) }
        p.chipEffectSoftGlow.setOnClickListener { viewModel.selectEffectType(EffectType.SOFT_GLOW) }

        p.sliderEffectIntensity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateEffectIntensity(value)
            }
        }

        p.btnEffectsReset.setOnClickListener { viewModel.resetAllEffects() }
        p.btnEffectsCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnEffectsApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupTextPanel() {
        val p = binding.panelText
        val colorOptions = StickerCatalog.getTextColors().map { SwatchOption.SolidColor(it) }
        textColorAdapter = ColorSwatchAdapter(colorOptions) { opt ->
            if (opt is SwatchOption.SolidColor) {
                viewModel.updateSelectedTextColor(opt.colorInt)
            }
        }
        p.rvTextColors.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvTextColors.adapter = textColorAdapter

        p.btnAddText.setOnClickListener { showTextInputDialog(isEditing = false, initial = "") }
        p.btnEditText.setOnClickListener {
            val current = viewModel.uiState.value.selectedTextLayer()?.text.orEmpty()
            if (current.isNotEmpty()) {
                showTextInputDialog(isEditing = true, initial = current)
            } else {
                showTextInputDialog(isEditing = false, initial = "")
            }
        }
        p.btnDeleteText.setOnClickListener { viewModel.deleteSelectedText() }
        p.btnTextBold.setOnClickListener { viewModel.toggleSelectedTextBold() }
        p.btnTextItalic.setOnClickListener { viewModel.toggleSelectedTextItalic() }
        p.btnAlignLeft.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.LEFT) }
        p.btnAlignCenter.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.CENTER) }
        p.btnAlignRight.setOnClickListener { viewModel.updateSelectedTextAlignment(TextAlignOption.RIGHT) }

        p.sliderTextSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedTextSize(value)
            }
        }

        p.btnTextCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnTextApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupStickersPanel() {
        val p = binding.panelStickers
        stickerAdapter = StickerAdapter(StickerCatalog.getStickers()) { asset ->
            viewModel.addSticker(asset)
        }
        p.rvStickers.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvStickers.adapter = stickerAdapter

        p.sliderStickerSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedStickerScale(value)
            }
        }
        p.sliderStickerRotate.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateSelectedStickerRotation(value)
            }
        }
        p.btnDeleteSticker.setOnClickListener { viewModel.deleteSelectedSticker() }
        p.btnStickersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnStickersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupBackgroundPanel() {
        val p = binding.panelBackground
        val options = buildList {
            StickerCatalog.getSolidBackgroundColors().forEach { add(SwatchOption.SolidColor(it)) }
            BackgroundGradientPreset.entries.forEach { add(SwatchOption.GradientOption(it)) }
        }
        bgSwatchAdapter = ColorSwatchAdapter(options) { opt ->
            when (opt) {
                is SwatchOption.SolidColor -> viewModel.setBackgroundSolid(opt.colorInt)
                is SwatchOption.GradientOption -> viewModel.setBackgroundGradient(opt.preset)
            }
        }
        p.rvBackgroundSwatches.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        p.rvBackgroundSwatches.adapter = bgSwatchAdapter

        p.btnBgNone.setOnClickListener { viewModel.setBackgroundNone() }
        // ONLY this Replace Background button opens the image picker from the editor tools
        p.btnBgReplaceImage.setOnClickListener {
            pickBackgroundImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
        p.sliderBgPadding.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressSliderCallbacks) {
                viewModel.updateBackgroundPadding(value)
            }
        }
        p.btnBgCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnBgApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupLayersPanel() {
        val p = binding.panelLayers
        layerAdapter = LayerAdapter(
            onSelect = { viewModel.selectLayerFromPanel(it) },
            onToggleVisibility = { viewModel.toggleLayerVisibility(it) },
            onMoveUp = { viewModel.moveLayerOrder(it.id, moveUpInList = true) },
            onMoveDown = { viewModel.moveLayerOrder(it.id, moveUpInList = false) },
            onDelete = { viewModel.deleteLayer(it) }
        )
        p.rvLayers.layoutManager = LinearLayoutManager(this)
        p.rvLayers.adapter = layerAdapter

        p.btnLayersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        p.btnLayersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    private fun setupMoreToolsPanel() {
        val p = binding.panelMoreTools
        p.btnMoreFitScreen.setOnClickListener {
            binding.editorCanvas.fitToScreen()
            viewModel.closeActiveToolPanel(commit = false)
        }
        p.btnMoreChangePhoto.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = false)
            launchMainPhotoPicker()
        }
        p.btnMoreResetAll.setOnClickListener {
            viewModel.resetAllEdits()
        }
        p.btnMoreClose.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = false)
        }
    }

    private fun showTextInputDialog(isEditing: Boolean, initial: String) {
        val editText = TextInputEditText(this).apply {
            setHint(R.string.text_dialog_hint)
            setText(if (initial.isNotEmpty()) initial else getString(R.string.text_default_sample))
            setTextColor(ContextCompat.getColor(this@EditorActivity, R.color.text_primary))
            setSelection(text?.length ?: 0)
        }
        val pad = resources.getDimensionPixelSize(R.dimen.space_base)
        val container = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (isEditing) R.string.text_edit else R.string.text_add)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                val value = editText.text?.toString().orEmpty()
                if (isEditing) {
                    viewModel.updateSelectedTextContent(value)
                } else {
                    viewModel.addTextLayer(value)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: EditorUiState) {
        binding.editorLoadingIndicator.visibility = if (state.isLoading) View.VISIBLE else View.GONE

        if (state.loadError != null && !state.hasImage) {
            binding.emptyPhotoState.visibility = View.VISIBLE
            binding.tvEmptyPhotoMessage.text = if (state.isPermissionError) {
                getString(R.string.editor_load_permission_error)
            } else {
                getString(R.string.editor_load_format_error, state.loadError)
            }
        } else if (!state.hasImage && !state.isLoading) {
            binding.emptyPhotoState.visibility = View.VISIBLE
            binding.tvEmptyPhotoMessage.text = getString(R.string.editor_no_photo_title)
        } else {
            binding.emptyPhotoState.visibility = View.GONE
        }

        // Toolbar controls
        updateToolbarIconState(binding.btnUndo, state.canUndo)
        updateToolbarIconState(binding.btnRedo, state.canRedo)
        updateToolbarIconState(binding.btnBeforeAfter, state.hasImage)
        binding.btnExport.isEnabled = state.hasImage
        binding.btnExport.alpha = if (state.hasImage) 1f else 0.5f

        val displayBitmap = if (state.isComparingBefore) {
            state.originalPreviewBitmap
        } else {
            state.renderedBitmap
        }
        binding.tvBeforeAfterBadge.visibility =
            if (state.isComparingBefore && state.hasImage) View.VISIBLE else View.GONE

        val isCropMode = state.activeTool == EditorToolType.CROP && !state.isComparingBefore
        binding.editorCanvas.gesturesEnabled = !isCropMode

        if (displayBitmap != null && !displayBitmap.isRecycled) {
            val enteringCrop = isCropMode && !lastLoadedCropToolState
            binding.editorCanvas.setBitmap(
                newBitmap = displayBitmap,
                origW = state.originalWidth,
                origH = state.originalHeight,
                resetTransform = enteringCrop
            )
        }

        val bounds = binding.editorCanvas.getImageDisplayRect()

        // Interactive Text & Sticker Overlay Canvas
        val hasOverlays = state.workingSnapshot.textLayers.isNotEmpty() ||
            state.workingSnapshot.stickerLayers.isNotEmpty()
        if (state.hasImage && hasOverlays && !isCropMode && !state.isComparingBefore) {
            binding.overlayCanvas.visibility = View.VISIBLE
            val showSelection = state.activeTool == EditorToolType.TEXT ||
                state.activeTool == EditorToolType.STICKERS ||
                state.activeTool == EditorToolType.LAYERS
            binding.overlayCanvas.setState(
                bounds = bounds,
                newSnapshot = state.workingSnapshot,
                selectedId = state.selectedOverlayLayerId,
                showSelection = showSelection
            )
        } else {
            binding.overlayCanvas.visibility = View.GONE
        }

        if (isCropMode && state.hasImage) {
            binding.cropOverlay.visibility = View.VISIBLE
            if (bounds.width() > 0f) {
                binding.cropOverlay.setImageBounds(bounds, state.workingSnapshot.transform.cropRect)
            }
        } else {
            binding.cropOverlay.visibility = View.GONE
        }
        lastLoadedCropToolState = isCropMode

        toolAdapter.setActiveTool(state.activeTool)
        renderActivePanel(state)

        when (val exportStatus = state.exportStatus) {
            is ExportStatus.Success -> {
                val res = exportStatus.result
                Snackbar.make(
                    binding.root,
                    getString(R.string.export_success, res.fileName, res.width, res.height),
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.resetExportStatus()
            }
            is ExportStatus.Error -> {
                Snackbar.make(
                    binding.root,
                    getString(R.string.export_error_generic, exportStatus.message),
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.resetExportStatus()
            }
            else -> {}
        }
    }

    private fun renderActivePanel(state: EditorUiState) {
        val active = state.activeTool
        binding.panelContainer.visibility = if (active != null) View.VISIBLE else View.GONE

        binding.panelAdjust.root.visibility = if (active == EditorToolType.ADJUST) View.VISIBLE else View.GONE
        binding.panelCrop.root.visibility = if (active == EditorToolType.CROP) View.VISIBLE else View.GONE
        binding.panelRotateFlip.root.visibility =
            if (active == EditorToolType.ROTATE || active == EditorToolType.FLIP) View.VISIBLE else View.GONE
        binding.panelFilters.root.visibility = if (active == EditorToolType.FILTERS) View.VISIBLE else View.GONE
        binding.panelEffects.root.visibility =
            if (active == EditorToolType.EFFECTS || active == EditorToolType.BLUR) View.VISIBLE else View.GONE
        binding.panelText.root.visibility = if (active == EditorToolType.TEXT) View.VISIBLE else View.GONE
        binding.panelStickers.root.visibility = if (active == EditorToolType.STICKERS) View.VISIBLE else View.GONE
        binding.panelBackground.root.visibility = if (active == EditorToolType.BACKGROUND) View.VISIBLE else View.GONE
        binding.panelLayers.root.visibility = if (active == EditorToolType.LAYERS) View.VISIBLE else View.GONE
        binding.panelMoreTools.root.visibility = if (active == EditorToolType.MORE) View.VISIBLE else View.GONE

        suppressSliderCallbacks = true
        try {
            when (active) {
                EditorToolType.ADJUST -> {
                    val sel = state.selectedAdjustment
                    val value = state.workingSnapshot.adjustments.getValue(sel)
                    binding.panelAdjust.tvAdjustmentName.setText(sel.labelRes)
                    binding.panelAdjust.tvAdjustmentValue.text = value.roundToInt().toString()
                    binding.panelAdjust.sliderAdjustment.valueFrom = sel.min
                    binding.panelAdjust.sliderAdjustment.valueTo = sel.max
                    binding.panelAdjust.sliderAdjustment.value = value.coerceIn(sel.min, sel.max)
                    adjustmentAdapter.updateSelection(sel, state.workingSnapshot.adjustments)
                }

                EditorToolType.CROP -> {
                    val deg = state.workingSnapshot.transform.straightenDegrees.roundToInt()
                    binding.panelCrop.tvStraightenDegrees.text =
                        getString(R.string.crop_degrees_format, deg)
                    binding.panelCrop.sliderStraighten.value = deg.toFloat().coerceIn(-45f, 45f)
                    cropRatioAdapter.setSelected(state.workingSnapshot.transform.aspectRatio)
                }

                EditorToolType.ROTATE, EditorToolType.FLIP -> {
                    val t = state.workingSnapshot.transform
                    val accent = ContextCompat.getColor(this, R.color.accent_coral)
                    val white = ContextCompat.getColor(this, R.color.text_primary)
                    binding.panelRotateFlip.ivFlipHorizontalIcon.imageTintList =
                        ColorStateList.valueOf(if (t.flipHorizontal) accent else white)
                    binding.panelRotateFlip.ivFlipVerticalIcon.imageTintList =
                        ColorStateList.valueOf(if (t.flipVertical) accent else white)
                    val rot = ((t.rotationDegrees % 360) + 360) % 360
                    binding.panelRotateFlip.tvRotateFlipStatus.text =
                        if (rot == 0) getString(R.string.ed_tool_rotate) else "${getString(R.string.ed_tool_rotate)} ($rot°)"
                }

                EditorToolType.FILTERS -> {
                    if (state.filterThumbnails.isNotEmpty()) {
                        filterAdapter.submitThumbnails(state.filterThumbnails)
                    }
                    val filter = state.workingSnapshot.filter
                    filterAdapter.setSelected(filter.preset)
                    binding.panelFilters.tvSelectedFilterName.setText(filter.preset.labelRes)
                    binding.panelFilters.tvFilterIntensityValue.text =
                        getString(R.string.percent_format, filter.intensity.roundToInt())
                    binding.panelFilters.sliderFilterIntensity.isEnabled = filter.preset != FilterPreset.ORIGINAL
                    binding.panelFilters.sliderFilterIntensity.value = filter.intensity.coerceIn(0f, 100f)
                }

                EditorToolType.EFFECTS, EditorToolType.BLUR -> {
                    val eff = state.selectedEffect
                    val value = state.workingSnapshot.effects.getValue(eff)
                    binding.panelEffects.tvEffectName.setText(eff.labelRes)
                    binding.panelEffects.tvEffectValue.text =
                        getString(R.string.percent_format, value.roundToInt())
                    binding.panelEffects.sliderEffectIntensity.value = value.coerceIn(0f, 100f)
                    updateEffectChips(eff)
                }

                EditorToolType.TEXT -> {
                    val selectedText = state.selectedTextLayer()
                    val hasText = selectedText != null
                    val p = binding.panelText
                    p.btnEditText.isEnabled = hasText
                    p.btnEditText.alpha = if (hasText) 1f else 0.45f
                    p.btnDeleteText.isEnabled = hasText
                    p.btnDeleteText.alpha = if (hasText) 1f else 0.45f
                    p.sliderTextSize.isEnabled = hasText
                    if (selectedText != null) {
                        p.sliderTextSize.value = selectedText.fontSizeSp.coerceIn(14f, 72f)
                        p.tvTextSizeValue.text = "${selectedText.fontSizeSp.roundToInt()}sp"
                        styleTogglePill(p.btnTextBold, selectedText.isBold)
                        styleTogglePill(p.btnTextItalic, selectedText.isItalic)
                        styleTogglePill(p.btnAlignLeft, selectedText.alignment == TextAlignOption.LEFT)
                        styleTogglePill(p.btnAlignCenter, selectedText.alignment == TextAlignOption.CENTER)
                        styleTogglePill(p.btnAlignRight, selectedText.alignment == TextAlignOption.RIGHT)
                        textColorAdapter.setSelected(SwatchOption.SolidColor(selectedText.colorInt))
                    } else {
                        p.tvTextSizeValue.text = "28sp"
                        styleTogglePill(p.btnTextBold, false)
                        styleTogglePill(p.btnTextItalic, false)
                        styleTogglePill(p.btnAlignLeft, false)
                        styleTogglePill(p.btnAlignCenter, true)
                        styleTogglePill(p.btnAlignRight, false)
                        textColorAdapter.setSelected(null)
                    }
                }

                EditorToolType.STICKERS -> {
                    val selSticker = state.selectedStickerLayer()
                    val p = binding.panelStickers
                    val hasSticker = selSticker != null
                    p.btnDeleteSticker.isEnabled = hasSticker
                    p.btnDeleteSticker.alpha = if (hasSticker) 1f else 0.45f
                    p.stickerTransformControls.visibility = if (hasSticker) View.VISIBLE else View.GONE
                    if (selSticker != null) {
                        val sizePct = (selSticker.scale * 100f).roundToInt().coerceIn(8, 60)
                        val rotDeg = selSticker.rotationDegrees.roundToInt().coerceIn(-180, 180)
                        p.sliderStickerSize.value = sizePct.toFloat()
                        p.tvStickerSizeValue.text = getString(R.string.percent_format, sizePct)
                        p.sliderStickerRotate.value = rotDeg.toFloat()
                        p.tvStickerRotateValue.text = getString(R.string.crop_degrees_format, rotDeg)
                    }
                }

                EditorToolType.BACKGROUND -> {
                    val bg = state.workingSnapshot.background
                    val p = binding.panelBackground
                    p.sliderBgPadding.value = bg.paddingPercent.coerceIn(0f, 25f)
                    p.tvBgPaddingValue.text = getString(R.string.percent_format, bg.paddingPercent.roundToInt())
                    styleTogglePill(p.btnBgNone, bg.mode == BackgroundMode.NONE)
                    val swatchSel = when (bg.mode) {
                        BackgroundMode.SOLID -> SwatchOption.SolidColor(bg.solidColor)
                        BackgroundMode.GRADIENT -> SwatchOption.GradientOption(bg.gradientPreset)
                        else -> null
                    }
                    bgSwatchAdapter.setSelected(swatchSel)
                }

                EditorToolType.LAYERS -> {
                    val layers = state.workingSnapshot.buildOrderedLayers(
                        width = state.originalWidth,
                        height = state.originalHeight
                    )
                    binding.panelLayers.tvLayerCount.text = "${layers.size}"
                    layerAdapter.submitLayers(layers, state.selectedOverlayLayerId)
                }

                else -> Unit
            }
        } finally {
            suppressSliderCallbacks = false
        }
    }

    private fun styleTogglePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun updateEffectChips(selected: EffectType) {
        val p = binding.panelEffects
        styleTogglePill(p.chipEffectBlur, selected == EffectType.BLUR)
        styleTogglePill(p.chipEffectVignette, selected == EffectType.VIGNETTE)
        styleTogglePill(p.chipEffectGrain, selected == EffectType.GRAIN)
        styleTogglePill(p.chipEffectSoftGlow, selected == EffectType.SOFT_GLOW)
    }

    private fun updateToolbarIconState(button: ImageButton, enabled: Boolean) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.35f
    }

    private fun launchMainPhotoPicker() {
        pickMainPhotoLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun takeBestEffortPersistablePermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Photo Picker grants temporary read access automatically.
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    private fun handleBackAction() {
        val state = viewModel.uiState.value
        if (state.activeTool != null) {
            viewModel.closeActiveToolPanel(commit = false)
            return
        }
        if (state.hasUnsavedChanges) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_discard_title)
                .setMessage(R.string.editor_discard_message)
                .setPositiveButton(R.string.editor_discard_confirm) { _, _ -> finish() }
                .setNegativeButton(R.string.editor_keep_editing, null)
                .show()
        } else {
            finish()
        }
    }

    companion object {
        private const val EXTRA_IMAGE_URI = "extra_editor_image_uri"
        private const val EXTRA_DRAWABLE_RES = "extra_editor_drawable_res"
        private const val EXTRA_INITIAL_TOOL = "extra_editor_initial_tool"
        private const val TAG_EXPORT_SHEET = "export_bottom_sheet"

        fun createUriIntent(
            context: Context,
            uri: Uri,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            // CRITICAL: Transfer temporary Photo Picker URI read grant to EditorActivity
            data = uri
            clipData = ClipData.newRawUri("selected_image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(EXTRA_IMAGE_URI, uri.toString())
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createDrawableIntent(
            context: Context,
            @DrawableRes drawableRes: Int,
            initialTool: EditorToolType? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            putExtra(EXTRA_DRAWABLE_RES, drawableRes)
            initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
        }

        fun createToolIntent(
            context: Context,
            toolIdOrLabel: String,
            @DrawableRes previewDrawableRes: Int? = null
        ): Intent = Intent(context, EditorActivity::class.java).apply {
            previewDrawableRes?.let { putExtra(EXTRA_DRAWABLE_RES, it) }
            putExtra(EXTRA_INITIAL_TOOL, mapToEditorTool(toolIdOrLabel).name)
        }

        fun mapToEditorTool(idOrLabel: String): EditorToolType {
            return when (idOrLabel.lowercase()) {
                "crop", "resize" -> EditorToolType.CROP
                "adjust", "enhance", "ai_enhance" -> EditorToolType.ADJUST
                "filters" -> EditorToolType.FILTERS
                "effects" -> EditorToolType.EFFECTS
                "blur", "blur_bg", "blur bg" -> EditorToolType.BLUR
                "rotate" -> EditorToolType.ROTATE
                "flip" -> EditorToolType.FLIP
                "text" -> EditorToolType.TEXT
                "stickers" -> EditorToolType.STICKERS
                "remove_bg", "remove bg", "replace", "ai_bg_remover", "ai_bg_gen" -> EditorToolType.BACKGROUND
                "layers" -> EditorToolType.LAYERS
                else -> EditorToolType.MORE
            }
        }
    }
}
