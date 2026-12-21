package com.veux.player

import com.veuxplayer.app.R
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ChannelAdapter(
    private val onClick: (Int, TvChannel) -> Unit,
    private val onLongClick: (TvChannel) -> Unit,
    private val epgProvider: (TvChannel) -> String
) : RecyclerView.Adapter<ChannelAdapter.Holder>() {

    private var items: List<TvChannel> = emptyList()
    private var viewMode: ViewMode = ViewMode.LIST

    fun submitList(newItems: List<TvChannel>, mode: ViewMode) {
        items = newItems
        viewMode = mode
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = viewMode.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layoutId = when (ViewMode.entries[viewType]) {
            ViewMode.LIST -> R.layout.item_channel_list
            ViewMode.TILE, ViewMode.GRID -> R.layout.item_channel_grid
        }
        val view = LayoutInflater.from(parent.context).inflate(layoutId, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val ch = items[position]
        holder.tvTitle.text = "${position + 1}. ${ch.name}"
        holder.tvEpg.text = epgProvider(ch).ifBlank { ch.group }
        if (!ch.logo.isNullOrBlank()) {
            holder.ivLogo.visibility = View.VISIBLE
            holder.ivLogo.load(ch.logo) {
                crossfade(false)
            }
        } else {
            holder.ivLogo.visibility = View.GONE
        }

        holder.itemView.setOnClickListener { onClick(position, ch) }
        holder.itemView.setOnLongClickListener {
            onLongClick(ch)
            true
        }
    }

    override fun getItemCount(): Int = items.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val ivLogo: ImageView = view.findViewById(R.id.ivLogo)
        val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        val tvEpg: TextView = view.findViewById(R.id.tvEpg)
    }
}
