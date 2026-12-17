package com.batterymonitor.hyper.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.MainActivity
import com.batterymonitor.hyper.model.AnomalyRow

/** Third tab: anomalies during idle (drain spikes, rapid level drops, heating). */
class AnomaliesView(
    private val act: MainActivity,
    private val onClear: () -> Unit
) : LinearLayout(act) {

    private val summary: TextView
    private val emptyView: TextView
    private val adapter = AnomalyAdapter()

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BG)
        setPadding(0, dp(10f), 0, 0)

        val row = LinearLayout(act)
        row.orientation = HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), 0, dp(14f), dp(6f))
        summary = act.tv("Аномалий: 0", 14f, Palette.TEXT, bold = true)
        row.addView(summary, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val clearBtn = act.pillButton("Очистить", small = true) { onClear() }
        row.addView(clearBtn)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val frame = FrameLayout(act)
        val list = ListView(act)
        list.divider = ColorDrawable(Color.TRANSPARENT)
        list.dividerHeight = dp(6f)
        list.setPadding(dp(10f), dp(4f), dp(10f), dp(86f))
        list.clipToPadding = false
        list.setSelector(ColorDrawable(Color.TRANSPARENT))
        list.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        emptyView = act.tv(
            "Аномалий пока нет.\n\nСкачки тока и нагрева в простое, а также резкое падение заряда " +
                "фиксируются при выключенном экране, когда устройство не заряжается. " +
                "В описании указываются процесс, сеть и wakelock в момент события.",
            13f, Palette.DIM
        )
        emptyView.gravity = Gravity.CENTER
        emptyView.setPadding(dp(26f), dp(30f), dp(26f), dp(30f))
        list.emptyView = emptyView
        list.adapter = adapter
        frame.addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(emptyView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun setData(list: List<AnomalyRow>) {
        adapter.submit(list)
        summary.text = "Аномалий: ${list.size}"
    }

    private inner class AnomalyAdapter : BaseAdapter() {
        private var items: List<AnomalyRow> = emptyList()

        fun submit(list: List<AnomalyRow>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val a = items[position]
            val color = Palette.severity(a.severity)
            val root = LinearLayout(act)
            root.orientation = VERTICAL
            root.background = roundedDrawable(Palette.CARD, 14f, Palette.STROKE, 1f)
            root.setPadding(dp(12f), dp(10f), dp(12f), dp(11f))

            val top = LinearLayout(act)
            top.orientation = HORIZONTAL
            top.gravity = Gravity.CENTER_VERTICAL
            val dot = View(act)
            dot.background = ovalDrawable(color)
            val dotLp = LinearLayout.LayoutParams(dp(9f), dp(9f))
            dotLp.rightMargin = dp(8f)
            top.addView(dot, dotLp)
            val title = act.tv(a.title, 14f, color, bold = true)
            top.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val time = act.tv(Fmt.dateTime(a.ts) + " · " + Fmt.time(a.ts), 11f, Palette.DIM)
            top.addView(time)
            root.addView(top)

            val detail = act.tv(a.detail, 12.5f, Palette.TEXT)
            detail.setLineSpacing(dp(2f).toFloat(), 1f)
            detail.setPadding(0, dp(6f), 0, 0)
            root.addView(detail)

            val meta = buildString {
                append("Заряд ").append(a.level).append("%")
                if (a.currentMa > 0.0) append(" · ").append(Fmt.n1(a.currentMa)).append(" мА")
                if (a.tempC > 0.0) append(" · ").append(Fmt.n1(a.tempC)).append("°C")
                if (a.network.isNotBlank()) append(" · ").append(a.network)
            }
            val metaTv = act.tv(meta, 11f, Palette.DIM)
            metaTv.setPadding(0, dp(6f), 0, 0)
            root.addView(metaTv)
            return root
        }
    }
}
