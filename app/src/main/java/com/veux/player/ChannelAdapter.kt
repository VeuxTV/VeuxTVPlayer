package com.veux.player

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

data class TvChannelItem(
    val number: Int,
    val name: String,
    val url: String,
    val logo: String? = null,
    val group: String? = null,
    val epgTitle: String? = null
)

class ChannelAdapter(
    private val onChannelClick: (Int, TvChannelItem) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private val items = mutableListOf<TvChannelItem>()
    var activeIndex: Int = -1
        private set

    fun submitList(newItems: List<TvChannelItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        val old = activeIndex
        activeIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (activeIndex in items.indices) notifyItemChanged(activeIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(android.R.layout.simple_list_item_2, parent, false)
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val item = items[position]
        val isSelected = position == activeIndex
        holder.bind(item, isSelected)
        holder.itemView.setOnClickListener {
            setActiveIndex(position)
            onChannelClick(position, item)
        }
    }

    override fun getItemCount(): Int = items.size

    class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val titleView: TextView = itemView.findViewById(android.R.id.text1)
        private val subtitleView: TextView = itemView.findViewById(android.R.id.text2)
        private val logoView: ImageView? = itemView.findViewById(android.R.id.icon)

        fun bind(item: TvChannelItem, isSelected: Boolean) {
            titleView.text = "${item.number}. ${item.name}"
            subtitleView.text = item.epgTitle ?: "Программа отсутствует"

            titleView.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#D0D0D0"))
            subtitleView.setTextColor(if (isSelected) Color.parseColor("#A5F3FC") else Color.parseColor("#9E9E9E"))

            itemView.setBackgroundColor(
                if (isSelected) Color.parseColor("#3338BDF8") else Color.TRANSPARENT
            )
            itemView.isSelected = isSelected
            itemView.isFocusable = true
            itemView.isFocusableInTouchMode = true

            logoView?.let { img ->
                if (!item.logo.isNullOrBlank()) {
                    img.visibility = View.VISIBLE
                    img.load(item.logo) {
                        crossfade(true)
                    }
                } else {
                    img.visibility = View.GONE
                }
            }
        }
    }
}
