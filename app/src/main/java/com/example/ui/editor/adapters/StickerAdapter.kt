package com.example.ui.editor.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.data.StickerAsset
import com.example.databinding.ItemStickerBinding

class StickerAdapter(
    private val stickers: List<StickerAsset>,
    private val onStickerClick: (StickerAsset) -> Unit
) : RecyclerView.Adapter<StickerAdapter.StickerViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StickerViewHolder {
        val binding = ItemStickerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return StickerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: StickerViewHolder, position: Int) {
        holder.bind(stickers[position])
    }

    override fun getItemCount(): Int = stickers.size

    inner class StickerViewHolder(
        private val binding: ItemStickerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StickerAsset) {
            binding.ivStickerThumb.setImageResource(item.drawableRes)
            binding.tvStickerLabel.setText(item.labelRes)
            binding.root.setOnClickListener { onStickerClick(item) }
        }
    }
}
