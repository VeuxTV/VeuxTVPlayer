package com.veux.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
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
        return SectionHolder(
            view = v,
            pool = pool,
            onOpenCategoryList = onOpenCategoryList,
            onChannelClick = onChannelClick,
            onChannelLongClick = onChannelLongClick,
            epgProvider = epgProvider,
            channelNumberProvider = channelNumberProvider
        )
    }

    override fun onBindViewHolder(holder: SectionHolder, position: Int) {
        holder.bind(shelves[position])
    }

    override fun getItemCount(): Int = shelves.size

    class SectionHolder(
        view: View,
        pool: RecyclerView.RecycledViewPool,
        onOpenCategoryList: (String) -> Unit,
        onChannelClick: (TvChannel) -> Unit,
        onChannelLongClick: (TvChannel) -> Unit,
        epgProvider: (TvChannel) -> EpgProgram?,
        channelNumberProvider: (TvChannel) -> Int
    ) : RecyclerView.ViewHolder(view) {
        val tvCategoryTitle: TextView = view.findViewById(R.id.tvCategoryTitle)
        val btnList: TextView = view.findViewById(R.id.btnCategoryChannelList)
        val rvChannels: RecyclerView = view.findViewById(R.id.rvCategoryChannels)
        private var currentShelfTitle: String = ""
        private val cardAdapter = ShelfCardAdapter(
            onClick = onChannelClick,
            onLongClick = onChannelLongClick,
            epgProvider = epgProvider,
            channelNumberProvider = channelNumberProvider
        )

        init {
            rvChannels.layoutManager =
                LinearLayoutManager(view.context, LinearLayoutManager.HORIZONTAL, false)
            rvChannels.setRecycledViewPool(pool)
            rvChannels.setHasFixedSize(true)
            rvChannels.itemAnimator = null
            rvChannels.adapter = cardAdapter
            btnList.setOnClickListener {
                if (currentShelfTitle.isNotEmpty()) onOpenCategoryList(currentShelfTitle)
            }
        }

        fun bind(shelf: CategoryShelf) {
            currentShelfTitle = shelf.title
            tvCategoryTitle.text = shelf.title
            cardAdapter.submitList(shelf.channels)
        }
    }

    private class ShelfCardAdapter(
        private val onClick: (TvChannel) -> Unit,
        private val onLongClick: (TvChannel) -> Unit,
        private val epgProvider: (TvChannel) -> EpgProgram?,
        private val channelNumberProvider: (TvChannel) -> Int
    ) : RecyclerView.Adapter<ShelfCardAdapter.CardHolder>() {

        private var channels: List<TvChannel> = emptyList()

        fun submitList(items: List<TvChannel>) {
            channels = items
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_channel_shelf_card, parent, false)
            return CardHolder(v, onClick, onLongClick)
        }

        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val ch = channels[position]
            val num = channelNumberProvider(ch)
            val prog = epgProvider(ch)
            holder.bind(ch, num, prog)
        }

        override fun onViewRecycled(holder: CardHolder) {
            super.onViewRecycled(holder)
            holder.clear()
        }

        override fun getItemCount(): Int = channels.size

        class CardHolder(
            view: View,
            private val onClick: (TvChannel) -> Unit,
            private val onLongClick: (TvChannel) -> Unit
        ) : RecyclerView.ViewHolder(view) {
            val ivLogo: ImageView = view.findViewById(R.id.ivLogo)
            val pbProgress: ProgressBar = view.findViewById(R.id.pbEpgProgress)
            val tvTitle: TextView = view.findViewById(R.id.tvTitle)
            val tvEpg: TextView = view.findViewById(R.id.tvEpg)
            private var currentChannel: TvChannel? = null

            init {
                view.setOnClickListener { currentChannel?.let(onClick) }
                view.setOnLongClickListener {
                    currentChannel?.let(onLongClick)
                    true
                }
            }

            fun bind(ch: TvChannel, num: Int, prog: EpgProgram?) {
                ivLogo.dispose()
                currentChannel = ch
                tvTitle.text = "$num. ${ch.name}"
                tvEpg.text = prog?.title ?: "Программа отсутствует"

                if (prog != null && prog.endMillis > prog.startMillis) {
                    val now = System.currentTimeMillis()
                    val pct = (((now - prog.startMillis).toFloat() / (prog.endMillis - prog.startMillis)) * 100f)
                        .toInt().coerceIn(0, 100)
                    pbProgress.visibility = View.VISIBLE
                    pbProgress.progress = pct
                } else {
                    pbProgress.visibility = View.INVISIBLE
                }

                if (!ch.logo.isNullOrBlank()) {
                    ivLogo.load(ch.logo) { crossfade(false) }
                } else {
                    ivLogo.setImageDrawable(null)
                }
            }

            fun clear() {
                currentChannel = null
                ivLogo.dispose()
                ivLogo.setImageDrawable(null)
            }
        }
    }
}
