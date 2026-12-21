package com.veux.player

import com.veuxplayer.app.R
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load

data class CategoryShelf(
    val title: String,
    val channels: List<TvChannel>
)

class CategoryShelfAdapter(
    private val onOpenCategoryList: (String) -> Unit,
    private val onChannelClick: (TvChannel) -> Unit,
    private val onChannelLongClick: (TvChannel) -> Unit,
    private val epgProvider: (TvChannel) -> EpgProgram?,
    private val channelNumberProvider: (TvChannel) -> Int
) : RecyclerView.Adapter<CategoryShelfAdapter.SectionHolder>() {

    private var shelves: List<CategoryShelf> = emptyList()
    private val pool = RecyclerView.RecycledViewPool()

    fun submitShelves(items: List<CategoryShelf>) {
        shelves = items
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionHolder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category_section, parent, false)
        return SectionHolder(v)
    }

    override fun onBindViewHolder(holder: SectionHolder, position: Int) {
        val shelf = shelves[position]
        holder.tvCategoryTitle.text = shelf.title
        holder.btnList.setOnClickListener { onOpenCategoryList(shelf.title) }

        holder.rvChannels.layoutManager =
            LinearLayoutManager(holder.itemView.context, LinearLayoutManager.HORIZONTAL, false)
        holder.rvChannels.setRecycledViewPool(pool)
        holder.rvChannels.adapter = ShelfCardAdapter(
            channels = shelf.channels,
            onClick = onChannelClick,
            onLongClick = onChannelLongClick,
            epgProvider = epgProvider,
            channelNumberProvider = channelNumberProvider
        )
    }

    override fun getItemCount(): Int = shelves.size

    class SectionHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvCategoryTitle: TextView = view.findViewById(R.id.tvCategoryTitle)
        val btnList: TextView = view.findViewById(R.id.btnCategoryChannelList)
        val rvChannels: RecyclerView = view.findViewById(R.id.rvCategoryChannels)
    }

    private class ShelfCardAdapter(
        private val channels: List<TvChannel>,
        private val onClick: (TvChannel) -> Unit,
        private val onLongClick: (TvChannel) -> Unit,
        private val epgProvider: (TvChannel) -> EpgProgram?,
        private val channelNumberProvider: (TvChannel) -> Int
    ) : RecyclerView.Adapter<ShelfCardAdapter.CardHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_channel_shelf_card, parent, false)
            return CardHolder(v)
        }

        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val ch = channels[position]
            val num = channelNumberProvider(ch)
            val prog = epgProvider(ch)

            holder.tvTitle.text = "$num. ${ch.name}"
            holder.tvEpg.text = prog?.title ?: "Программа отсутствует"

            if (prog != null && prog.endMillis > prog.startMillis) {
                val now = System.currentTimeMillis()
                val pct = (((now - prog.startMillis).toFloat() / (prog.endMillis - prog.startMillis)) * 100f)
                    .toInt().coerceIn(0, 100)
                holder.pbProgress.visibility = View.VISIBLE
                holder.pbProgress.progress = pct
            } else {
                holder.pbProgress.visibility = View.INVISIBLE
            }

            if (!ch.logo.isNullOrBlank()) {
                holder.ivLogo.load(ch.logo) { crossfade(false) }
            } else {
                holder.ivLogo.setImageDrawable(null)
            }

            holder.itemView.setOnClickListener { onClick(ch) }
            holder.itemView.setOnLongClickListener {
                onLongClick(ch)
                true
            }
        }

        override fun getItemCount(): Int = channels.size

        class CardHolder(view: View) : RecyclerView.ViewHolder(view) {
            val ivLogo: ImageView = view.findViewById(R.id.ivLogo)
            val pbProgress: ProgressBar = view.findViewById(R.id.pbEpgProgress)
            val tvTitle: TextView = view.findViewById(R.id.tvTitle)
            val tvEpg: TextView = view.findViewById(R.id.tvEpg)
        }
    }
}
