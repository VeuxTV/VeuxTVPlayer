package com.veux.player

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load

class ChannelAdapter(
    private val onClick: (index: Int, item: TvChannelItem) -> Unit,
    private val onLongClick: ((index: Int, item: TvChannelItem) -> Unit)? = null
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private val items = mutableListOf<TvChannelItem>()
    private var activeIndex: Int = -1

    fun submitList(newItems: List<TvChannelItem>) {
        items.clear()
        items.addAll(newItems)
        if (activeIndex >= items.size) {
            activeIndex = -1
        }
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        val prev = activeIndex
        activeIndex = index
        if (prev in items.indices) notifyItemChanged(prev)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (11 * density).toInt()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(padH, padV, padH, padV)
            isFocusable = true
            isFocusableInTouchMode = true
            isLongClickable = true
        }

        val logo = ImageView(context).apply {
            id = View.generateViewId()
            val size = (44 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (10 * density).toInt()
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val title = TextView(context).apply {
            id = View.generateViewId()
            setTextColor(Color.WHITE)
            textSize = 16.5f
            maxLines = 1
        }

        val epg = TextView(context).apply {
            id = View.generateViewId()
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 13.2f
            maxLines = 1
        }

        textCol.addView(title)
        textCol.addView(epg)
        row.addView(logo)
        row.addView(textCol)

        return ChannelViewHolder(row, logo, title, epg)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, position, position == activeIndex)
    }

    override fun onViewRecycled(holder: ChannelViewHolder) {
        super.onViewRecycled(holder)
        holder.clear()
    }

    override fun getItemCount(): Int = items.size

    inner class ChannelViewHolder(
        itemView: View,
        private val ivLogo: ImageView,
        private val tvTitle: TextView,
        private val tvEpg: TextView
    ) : RecyclerView.ViewHolder(itemView) {

        fun bind(item: TvChannelItem, position: Int, isActive: Boolean) {
            ivLogo.dispose()
            tvTitle.text = "${item.number}. ${item.name}"
            tvEpg.text = item.epgTitle ?: "Программа отсутствует"

            if (!item.logo.isNullOrBlank()) {
                ivLogo.visibility = View.VISIBLE
                ivLogo.load(item.logo) { crossfade(false) }
            } else {
                ivLogo.setImageDrawable(null)
                ivLogo.visibility = View.GONE
            }

            itemView.isSelected = isActive
            itemView.setBackgroundColor(
                if (isActive) Color.parseColor("#333B82F6") else Color.TRANSPARENT
            )

            itemView.setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(
                    when {
                        hasFocus -> Color.parseColor("#662563EB")
                        isActive -> Color.parseColor("#333B82F6")
                        else -> Color.TRANSPARENT
                    }
                )
            }

            itemView.setOnClickListener {
                val idx = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
                items.getOrNull(idx)?.let { onClick(idx, it) }
            }

            itemView.setOnLongClickListener {
                val idx = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
                val current = items.getOrNull(idx) ?: return@setOnLongClickListener false
                val handler = onLongClick ?: return@setOnLongClickListener false
                handler(idx, current)
                true
            }
        }

        fun clear() {
            itemView.animate().cancel()
            itemView.setOnFocusChangeListener(null)
            itemView.setOnClickListener(null)
            itemView.setOnLongClickListener(null)
            ivLogo.dispose()
            ivLogo.setImageDrawable(null)
        }
    }
}
