package com.example.ui.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemSavedProjectBinding
import com.example.model.PixoraProjectSummary

class SavedProjectAdapter(
    private val onOpen: (PixoraProjectSummary) -> Unit,
    private val onDelete: (PixoraProjectSummary) -> Unit
) : RecyclerView.Adapter<SavedProjectAdapter.ViewHolder>() {

    private var items: List<PixoraProjectSummary> = emptyList()

    fun submitList(list: List<PixoraProjectSummary>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSavedProjectBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item)
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemSavedProjectBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: PixoraProjectSummary) {
            binding.tvSavedProjectName.text = item.projectName
            binding.tvSavedProjectMeta.text = binding.root.context.getString(
                R.string.projects_item_meta,
                item.canvasWidth,
                item.canvasHeight,
                item.layerCount
            )
            binding.root.setOnClickListener { onOpen(item) }
            binding.btnDeleteSavedProject.setOnClickListener { onDelete(item) }
        }
    }
}
