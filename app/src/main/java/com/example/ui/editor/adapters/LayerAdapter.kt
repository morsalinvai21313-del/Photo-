package com.example.ui.editor.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemLayerBinding
import com.example.model.BackgroundMode
import com.example.model.EditorLayerItem

class LayerAdapter(
    private val onSelect: (EditorLayerItem) -> Unit,
    private val onToggleVisibility: (EditorLayerItem) -> Unit,
    private val onMoveUp: (EditorLayerItem) -> Unit,
    private val onMoveDown: (EditorLayerItem) -> Unit,
    private val onDelete: (EditorLayerItem) -> Unit
) : RecyclerView.Adapter<LayerAdapter.LayerViewHolder>() {

    private var layers: List<EditorLayerItem> = emptyList()
    private var selectedId: String? = null

    fun submitLayers(newLayers: List<EditorLayerItem>, activeId: String?) {
        layers = newLayers
        selectedId = activeId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LayerViewHolder {
        val binding = ItemLayerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LayerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LayerViewHolder, position: Int) {
        val item = layers[position]
        val isOverlay = item is EditorLayerItem.TextLayer || item is EditorLayerItem.StickerLayer
        val overlayCount = layers.count { it is EditorLayerItem.TextLayer || it is EditorLayerItem.StickerLayer }
        val overlayIndex = layers.filter { it is EditorLayerItem.TextLayer || it is EditorLayerItem.StickerLayer }
            .indexOfFirst { it.id == item.id }

        holder.bind(
            item = item,
            isSelected = item.id == selectedId,
            canMoveUp = isOverlay && overlayIndex > 0,
            canMoveDown = isOverlay && overlayIndex in 0 until (overlayCount - 1),
            canDelete = item !is EditorLayerItem.ImageLayer
        )
    }

    override fun getItemCount(): Int = layers.size

    inner class LayerViewHolder(
        private val binding: ItemLayerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            item: EditorLayerItem,
            isSelected: Boolean,
            canMoveUp: Boolean,
            canMoveDown: Boolean,
            canDelete: Boolean
        ) {
            val ctx = binding.root.context
            binding.layerItemRoot.setBackgroundResource(
                if (isSelected) R.drawable.bg_filter_selected else R.drawable.bg_card_surface
            )

            binding.btnLayerVisibility.setImageResource(
                if (item.isVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
            )
            binding.btnLayerVisibility.alpha = if (item.isVisible) 1f else 0.45f

            when (item) {
                is EditorLayerItem.ImageLayer -> {
                    binding.tvLayerTitle.setText(R.string.layers_main_image)
                    binding.tvLayerSubtitle.text = "${item.width} × ${item.height} px"
                }
                is EditorLayerItem.BackgroundLayer -> {
                    binding.tvLayerTitle.setText(R.string.layers_background)
                    binding.tvLayerSubtitle.text = when (item.mode) {
                        BackgroundMode.SOLID -> ctx.getString(R.string.bg_solid_tab)
                        BackgroundMode.GRADIENT -> ctx.getString(R.string.bg_gradient_tab)
                        BackgroundMode.IMAGE -> ctx.getString(R.string.bg_image_btn)
                        BackgroundMode.NONE -> ctx.getString(R.string.bg_none)
                    }
                }
                is EditorLayerItem.TextLayer -> {
                    binding.tvLayerTitle.text = ctx.getString(R.string.layers_text_prefix, item.layer.text)
                    binding.tvLayerSubtitle.text = "${item.layer.fontSizeSp.toInt()}sp"
                }
                is EditorLayerItem.StickerLayer -> {
                    binding.tvLayerTitle.text = ctx.getString(
                        R.string.layers_sticker_prefix,
                        ctx.getString(item.layer.labelRes)
                    )
                    binding.tvLayerSubtitle.text = "${(item.layer.scale * 100).toInt()}% • ${item.layer.rotationDegrees.toInt()}°"
                }
            }

            binding.btnLayerUp.visibility = if (canMoveUp) View.VISIBLE else View.GONE
            binding.btnLayerDown.visibility = if (canMoveDown) View.VISIBLE else View.GONE
            binding.btnLayerDelete.visibility = if (canDelete) View.VISIBLE else View.GONE

            binding.layerItemRoot.setOnClickListener { onSelect(item) }
            binding.btnLayerVisibility.setOnClickListener { onToggleVisibility(item) }
            binding.btnLayerUp.setOnClickListener { onMoveUp(item) }
            binding.btnLayerDown.setOnClickListener { onMoveDown(item) }
            binding.btnLayerDelete.setOnClickListener { onDelete(item) }

            val titleColor = if (item.isVisible) R.color.text_primary else R.color.text_muted
            binding.tvLayerTitle.setTextColor(ContextCompat.getColor(ctx, titleColor))
        }
    }
}
