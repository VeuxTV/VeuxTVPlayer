package com.veux.player

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed class EpgListRow {
    data class DayHeader(val label: String) : EpgListRow()
    data class ProgramRow(val program: EpgProgram) : EpgListRow()
}

class EpgAdapter(
    private val timeZoneId: String,
    private val onProgramClick: (EpgProgram) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<EpgListRow> = emptyList()

    private val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply {
        timeZone = TimeZone.getTimeZone(timeZoneId)
    }
    private val dayFmt = SimpleDateFormat("EEE, dd.MM.yyyy", Locale("ru")).apply {
        timeZone = TimeZone.getTimeZone(timeZoneId)
    }

    fun submitPrograms(programs: List<EpgProgram>, isWeekMode: Boolean) {
        val out = mutableListOf<EpgListRow>()
        var lastDay: String? = null
        for (prog in programs) {
            if (isWeekMode) {
                val dayLabel = dayFmt.format(Date(prog.startMillis))
                if (dayLabel != lastDay) {
                    out.add(EpgListRow.DayHeader(dayLabel))
                    lastDay = dayLabel
                }
            }
            out.add(EpgListRow.ProgramRow(prog))
        }
        rows = out
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is EpgListRow.DayHeader -> 0
        is EpgListRow.ProgramRow -> 1
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = parent.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (11 * density).toInt()

        return if (viewType == 0) {
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, (15 * density).toInt(), padH, (7 * density).toInt())
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val lineLeft = View(parent.context).apply {
                setBackgroundColor(0xFF374151.toInt())
                layoutParams = LinearLayout.LayoutParams(0, (1 * density).toInt().coerceAtLeast(1), 1f)
            }
            val tvDay = TextView(parent.context).apply {
                id = View.generateViewId()
                setTextColor(0xFF93C5FD.toInt())
                textSize = 14.3f
                setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
            }
            val lineRight = View(parent.context).apply {
                setBackgroundColor(0xFF374151.toInt())
                layoutParams = LinearLayout.LayoutParams(0, (1 * density).toInt().coerceAtLeast(1), 1f)
            }
            container.addView(lineLeft)
            container.addView(tvDay)
            container.addView(lineRight)
            HeaderVH(container, tvDay)
        } else {
            val box = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padH, padV, padH, padV)
                isFocusable = true
                isFocusableInTouchMode = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val tvTime = TextView(parent.context).apply {
                setTextColor(0xFF9CA3AF.toInt())
                textSize = 13.2f
            }
            val tvTitle = TextView(parent.context).apply {
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 16.5f
                setPadding(0, (2 * density).toInt(), 0, 0)
            }
            box.addView(tvTime)
            box.addView(tvTitle)
            ProgramVH(box, tvTime, tvTitle, onProgramClick)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is EpgListRow.DayHeader -> (holder as HeaderVH).tvDay.text = row.label
            is EpgListRow.ProgramRow -> {
                val vh = holder as ProgramVH
                val p = row.program
                val start = timeFmt.format(Date(p.startMillis))
                val end = timeFmt.format(Date(p.endMillis))
                vh.bind(p, "$start — $end")
            }
        }
    }

    override fun getItemCount(): Int = rows.size

    private class HeaderVH(view: View, val tvDay: TextView) : RecyclerView.ViewHolder(view)
    private class ProgramVH(
        view: View,
        val tvTime: TextView,
        val tvTitle: TextView,
        private val onProgramClick: (EpgProgram) -> Unit
    ) : RecyclerView.ViewHolder(view) {
        private var currentProgram: EpgProgram? = null

        init {
            view.setOnClickListener {
                currentProgram?.let(onProgramClick)
            }
        }

        fun bind(program: EpgProgram, rangeLabel: String) {
            currentProgram = program
            tvTime.text = rangeLabel
            tvTitle.text = program.title
        }
    }
}
