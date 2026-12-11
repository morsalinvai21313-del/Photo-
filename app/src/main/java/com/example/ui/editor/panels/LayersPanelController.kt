package com.example.ui.editor.panels

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.DialogMergeLayersBinding
import com.example.databinding.PanelLayerActionsBinding
import com.example.databinding.PanelLayersBinding
import com.example.engine.LayerZOrderAction
import com.example.model.EditorLayerItem
import com.example.model.LayerLockMode
import com.example.ui.editor.EditorUiState
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.adapters.LayerAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText

class LayersPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelLayersBinding,
    private val viewModel: EditorViewModel,
    private val onOpenImagePicker: () -> Unit
) {

    private var itemTouchHelper: ItemTouchHelper? = null

    private val layerAdapter = LayerAdapter(
        onSelect = { viewModel.selectLayerFromPanel(it) },
        onToggleMultiSelect = { viewModel.toggleLayerMultiSelect(it.id) },
        onToggleGroupCollapse = { viewModel.toggleGroupCollapsed(it.id) },
        onToggleVisibility = { viewModel.toggleLayerVisibility(it) },
        onToggleLock = { viewModel.toggleLayerLock(it) },
        onMoveUp = { viewModel.moveLayerOrder(it.id, moveUpInList = true) },
        onMoveDown = { viewModel.moveLayerOrder(it.id, moveUpInList = false) },
        onOpenActions = { showLayerActionsDialog(it) },
        onDelete = { viewModel.deleteLayer(it) },
        onStartDrag = { vh -> itemTouchHelper?.startDrag(vh) }
    )

    fun setup() {
        binding.rvLayers.layoutManager = LinearLayoutManager(activity)
        binding.rvLayers.adapter = layerAdapter

        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            private var movedDuringDrag = false

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val item = layerAdapter.getItemAt(viewHolder.bindingAdapterPosition)
                val dragFlags = if (layerAdapter.isDraggableOverlay(item)) {
                    ItemTouchHelper.UP or ItemTouchHelper.DOWN
                } else {
                    0
                }
                return makeMovementFlags(dragFlags, 0)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val moved = layerAdapter.moveItem(
                    viewHolder.bindingAdapterPosition,
                    target.bindingAdapterPosition
                )
                if (moved) movedDuringDrag = true
                return moved
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                if (movedDuringDrag) {
                    movedDuringDrag = false
                    viewModel.reorderLayersFromPanel(layerAdapter.currentOverlayIdsTopDown())
                }
            }
        }
        itemTouchHelper = ItemTouchHelper(callback).apply {
            attachToRecyclerView(binding.rvLayers)
        }

        binding.btnAddImageLayer.setOnClickListener { onOpenImagePicker() }
        binding.btnSelectAllLayers.setOnClickListener { viewModel.selectAllOverlayLayers() }
        binding.btnDeselectAllLayers.setOnClickListener { viewModel.deselectAllLayers() }
        binding.btnRangeSelectLayers.setOnClickListener { viewModel.rangeSelectLayer() }

        binding.btnGroupLayers.setOnClickListener {
            if (viewModel.uiState.value.selectedLayerIds.size < 2) {
                Snackbar.make(binding.root, R.string.layer_min_two_for_group, Snackbar.LENGTH_SHORT).show()
            } else {
                viewModel.groupSelectedLayers()
            }
        }

        binding.btnUngroupLayers.setOnClickListener {
            val state = viewModel.uiState.value
            val selId = state.selectedOverlayLayerId
            val targetGroupId = when {
                selId != null && state.workingSnapshot.findGroup(selId) != null -> selId
                selId != null -> state.workingSnapshot.getOverlayParentGroupId(selId)
                else -> state.selectedLayerIds.firstOrNull { state.workingSnapshot.findGroup(it) != null }
            }
            if (targetGroupId != null) {
                viewModel.ungroupLayer(targetGroupId)
            }
        }

        binding.btnMergeOverlays.setOnClickListener {
            confirmMergeSelectedLayers()
        }

        binding.btnLayersCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnLayersApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    fun render(state: EditorUiState) {
        val layers = state.workingSnapshot.buildOrderedLayers(
            width = state.originalWidth,
            height = state.originalHeight
        )
        binding.tvLayerCount.text = "(${layers.size})"

        val selectedCount = state.selectedLayerIds.size
        binding.tvSelectedLayersCount.text = if (selectedCount > 0) {
            activity.getString(R.string.layers_selected_count, selectedCount)
        } else {
            ""
        }

        val canGroup = selectedCount >= 2
        binding.btnGroupLayers.alpha = if (canGroup) 1f else 0.5f

        val selId = state.selectedOverlayLayerId
        val canUngroup = (selId != null && (state.workingSnapshot.findGroup(selId) != null ||
            state.workingSnapshot.getOverlayParentGroupId(selId) != null)) ||
            state.selectedLayerIds.any { state.workingSnapshot.findGroup(it) != null }
        binding.btnUngroupLayers.isEnabled = canUngroup
        binding.btnUngroupLayers.alpha = if (canUngroup) 1f else 0.4f

        val mergeTargets = viewModel.mergeTargetIdsForUi()
        val canMerge = mergeTargets.size >= 2
        binding.btnMergeOverlays.isEnabled = canMerge
        binding.btnMergeOverlays.alpha = if (canMerge) 1f else 0.4f

        layerAdapter.submitLayers(layers, state.selectedOverlayLayerId, state.selectedLayerIds)
    }

    private fun confirmMergeSelectedLayers() {
        val targets = viewModel.mergeTargetIdsForUi()
        if (targets.size < 2) {
            Snackbar.make(binding.root, R.string.layer_min_two_for_merge, Snackbar.LENGTH_SHORT).show()
            return
        }
        val dlgBinding = DialogMergeLayersBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvMergeDialogMessage.text = activity.getString(R.string.layers_merge_message, targets.size)

        MaterialAlertDialogBuilder(activity)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.layers_merge_confirm) { _, _ ->
                viewModel.mergeSelectedOrVisibleOverlays(activity)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showLayerActionsDialog(item: EditorLayerItem) {
        val actionsBinding = PanelLayerActionsBinding.inflate(LayoutInflater.from(activity))
        actionsBinding.tvLayerActionsTitle.text = when (item) {
            is EditorLayerItem.GroupLayer -> item.group.name
            is EditorLayerItem.TextLayer -> item.layer.customName ?: item.layer.text
            is EditorLayerItem.ShapeLayer -> item.layer.customName ?: activity.getString(item.layer.type.labelRes)
            is EditorLayerItem.StickerLayer -> item.layer.customName ?: activity.getString(item.layer.labelRes)
            is EditorLayerItem.ImageOverlayItem -> item.layer.customName ?: "Image Overlay"
            is EditorLayerItem.MergedLayer -> item.layer.customName
            is EditorLayerItem.ImageLayer -> activity.getString(R.string.layers_main_image)
            is EditorLayerItem.BackgroundLayer -> activity.getString(R.string.layers_background)
        }

        actionsBinding.actionLayerVisibility.setText(
            if (item.isVisible) R.string.layers_hide else R.string.layers_show
        )

        val currentLock = viewModel.uiState.value.workingSnapshot.getOverlayLockMode(item.id)
        styleLockPill(actionsBinding.actionLockNone, currentLock == LayerLockMode.NONE)
        styleLockPill(actionsBinding.actionLockPosition, currentLock == LayerLockMode.POSITION)
        styleLockPill(actionsBinding.actionLockTransform, currentLock == LayerLockMode.TRANSFORM)
        styleLockPill(actionsBinding.actionLockEdit, currentLock == LayerLockMode.EDIT)
        styleLockPill(actionsBinding.actionLockAll, currentLock == LayerLockMode.ALL)

        val isGroup = item is EditorLayerItem.GroupLayer
        val inGroup = item.parentGroupId != null
        actionsBinding.actionLayerUngroup.visibility = if (isGroup || inGroup) View.VISIBLE else View.GONE
        actionsBinding.actionLayerExportPng.visibility = if (item !is EditorLayerItem.ImageLayer && item !is EditorLayerItem.BackgroundLayer) View.VISIBLE else View.GONE

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(actionsBinding.root)
            .create()

        actionsBinding.actionLayerDuplicate.setOnClickListener {
            dialog.dismiss()
            viewModel.duplicateLayer(item)
        }
        actionsBinding.actionLayerRename.setOnClickListener {
            dialog.dismiss()
            showRenameDialog(item)
        }
        actionsBinding.actionLayerVisibility.setOnClickListener {
            dialog.dismiss()
            viewModel.toggleLayerVisibility(item)
        }

        actionsBinding.actionLayerBringFront.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.BRING_TO_FRONT)
        }
        actionsBinding.actionLayerForward.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.MOVE_FORWARD)
        }
        actionsBinding.actionLayerBackward.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.MOVE_BACKWARD)
        }
        actionsBinding.actionLayerSendBack.setOnClickListener {
            dialog.dismiss()
            viewModel.moveLayerZOrder(item.id, LayerZOrderAction.SEND_TO_BACK)
        }

        actionsBinding.actionLockNone.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.NONE)
        }
        actionsBinding.actionLockPosition.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.POSITION)
        }
        actionsBinding.actionLockTransform.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.TRANSFORM)
        }
        actionsBinding.actionLockEdit.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.EDIT)
        }
        actionsBinding.actionLockAll.setOnClickListener {
            dialog.dismiss()
            viewModel.setLayerLockMode(item.id, LayerLockMode.ALL)
        }

        actionsBinding.actionLayerGroup.setOnClickListener {
            dialog.dismiss()
            if (viewModel.uiState.value.selectedLayerIds.size >= 2) {
                viewModel.groupSelectedLayers()
            } else {
                Snackbar.make(binding.root, R.string.layer_min_two_for_group, Snackbar.LENGTH_SHORT).show()
            }
        }
        actionsBinding.actionLayerUngroup.setOnClickListener {
            dialog.dismiss()
            val gid = if (item is EditorLayerItem.GroupLayer) item.id else item.parentGroupId
            if (gid != null) viewModel.ungroupLayer(gid)
        }
        actionsBinding.actionLayerMerge.setOnClickListener {
            dialog.dismiss()
            confirmMergeSelectedLayers()
        }
        actionsBinding.actionLayerExportPng.setOnClickListener {
            dialog.dismiss()
            val rawName = "PIXORA_OBJ_${System.currentTimeMillis() / 1000}"
            viewModel.exportSingleSelectedLayer(activity, item.id, rawName)
        }
        actionsBinding.actionLayerDelete.setOnClickListener {
            dialog.dismiss()
            viewModel.deleteLayer(item)
        }

        dialog.show()
    }

    private fun styleLockPill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun showRenameDialog(item: EditorLayerItem) {
        val ctx: Context = activity
        val initial = when (item) {
            is EditorLayerItem.GroupLayer -> item.group.name
            is EditorLayerItem.ImageOverlayItem -> item.layer.customName ?: "Image Layer"
            is EditorLayerItem.TextLayer -> item.layer.customName ?: item.layer.text
            is EditorLayerItem.ShapeLayer -> item.layer.customName ?: ctx.getString(item.layer.type.labelRes)
            is EditorLayerItem.StickerLayer -> item.layer.customName ?: ctx.getString(item.layer.labelRes)
            is EditorLayerItem.MergedLayer -> item.layer.customName
            else -> ""
        }
        val editText = TextInputEditText(ctx).apply {
            setHint(R.string.layers_rename_hint)
            setText(initial)
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            setSelection(text?.length ?: 0)
        }
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.space_base)
        val container = FrameLayout(ctx).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.layers_rename_title)
            .setView(container)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                viewModel.renameLayer(item, editText.text?.toString().orEmpty())
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }
}
