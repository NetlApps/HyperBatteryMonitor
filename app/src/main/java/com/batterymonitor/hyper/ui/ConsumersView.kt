package com.batterymonitor.hyper.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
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
import com.batterymonitor.hyper.model.Cat
import com.batterymonitor.hyper.model.ConsumerAgg
import com.batterymonitor.hyper.model.Period
import com.batterymonitor.hyper.model.SortMode

/** Second tab: sortable/filterable consumer list (hardware, system, apps, wakelocks). */
class ConsumersView(
    private val act: MainActivity,
    private val onPeriodChanged: () -> Unit
) : LinearLayout(act) {

    private enum class TypeFilter(val label: String, val cats: Set<String>?) {
        ALL("Все", null),
        APPS("Приложения", setOf(Cat.APP)),
        SYSTEM("Система", setOf(Cat.SYSTEM, Cat.WAKELOCK, Cat.KERNEL_WL)),
        HARDWARE("Железо", setOf(Cat.HARDWARE))
    }

    var period: Period = Period.SINCE_CHARGE
        private set
    var sortMode: SortMode = SortMode.MAH_DESC
        private set
    private var typeFilter: TypeFilter = TypeFilter.ALL

    private val periodButtons = HashMap<Period, TextView>()
    private val typeButtons = HashMap<TypeFilter, TextView>()
    private val sortBtn: TextView
    private val summary: TextView
    private val emptyView: TextView
    private val adapter = ConsumerAdapter()
    private var raw: List<ConsumerAgg> = emptyList()

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BG)
        setPadding(0, dp(10f), 0, 0)

        // ---- period pills ----
        val pills = LinearLayout(act)
        pills.orientation = HORIZONTAL
        pills.setPadding(dp(8f), 0, dp(8f), 0)
        for (p in Period.values()) {
            val t = act.tv(p.label, 12.5f, Palette.DIM, bold = true)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(9f), 0, dp(9f))
            t.setOnClickListener {
                if (period != p) {
                    period = p
                    updatePills()
                    onPeriodChanged()
                }
            }
            val lp = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = dp(4f)
            lp.rightMargin = dp(4f)
            pills.addView(t, lp)
            periodButtons[p] = t
        }
        addView(pills, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        updatePills()

        // ---- type filter pills ----
        val typeRow = LinearLayout(act)
        typeRow.orientation = HORIZONTAL
        typeRow.setPadding(dp(8f), dp(8f), dp(8f), 0)
        for (f in TypeFilter.values()) {
            val t = act.tv(f.label, 12.5f, Palette.DIM, bold = true)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(9f), 0, dp(9f))
            t.setOnClickListener {
                if (typeFilter != f) {
                    typeFilter = f
                    updateTypePills()
                    applySort()
                }
            }
            val lp = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = dp(4f)
            lp.rightMargin = dp(4f)
            typeRow.addView(t, lp)
            typeButtons[f] = t
        }
        addView(typeRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        updateTypePills()

        // ---- sort + summary ----
        val row = LinearLayout(act)
        row.orientation = HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), dp(10f), dp(14f), dp(4f))
        sortBtn = act.pillButton("Сортировка: ${sortMode.label}", small = true) {}
        sortBtn.setOnClickListener {
            val modes = SortMode.values()
            sortMode = modes[(sortMode.ordinal + 1) % modes.size]
            sortBtn.text = "Сортировка: ${sortMode.label}"
            applySort()
        }
        row.addView(sortBtn)
        summary = act.tv("", 11.5f, Palette.DIM)
        summary.gravity = Gravity.END
        summary.setPadding(dp(8f), 0, 0, 0)
        row.addView(summary, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // ---- list ----
        val frame = FrameLayout(act)
        val list = ListView(act)
        list.divider = ColorDrawable(Color.TRANSPARENT)
        list.dividerHeight = dp(6f)
        list.setPadding(dp(10f), dp(6f), dp(10f), dp(86f))
        list.clipToPadding = false
        list.setSelector(ColorDrawable(Color.TRANSPARENT))
        list.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        emptyView = act.tv(
            "Нет данных за выбранный период.\n\nРасширенный уровень (мАч по железу, системам и приложениям) " +
                "появляется после выдачи прав DUMP через ADB или запуска Shizuku. " +
                "Без них показывается приблизительная оценка по UsageStats.",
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

    private fun updatePills() {
        for ((p, t) in periodButtons) {
            val sel = p == period
            t.setTextColor(if (sel) Palette.BG else Palette.DIM)
            t.background = if (sel) roundedDrawable(Palette.ACCENT, 11f)
            else roundedDrawable(Palette.CARD, 11f, Palette.STROKE, 1f)
        }
    }

    private fun updateTypePills() {
        for ((f, t) in typeButtons) {
            val sel = f == typeFilter
            t.setTextColor(if (sel) Palette.BG else Palette.DIM)
            t.background = if (sel) roundedDrawable(Palette.ACCENT, 11f)
            else roundedDrawable(Palette.CARD, 11f, Palette.STROKE, 1f)
        }
    }

    fun setData(list: List<ConsumerAgg>) {
        raw = list.filter { it.mah > 0.001 || it.bgMs > 500L }
        applySort()
    }

    private fun applySort() {
        val cats = typeFilter.cats
        val filtered = if (cats == null) raw else raw.filter { it.category in cats }
        val sorted = when (sortMode) {
            SortMode.MAH_DESC -> filtered.sortedWith(
                compareByDescending<ConsumerAgg> { it.mah }.thenByDescending { it.bgMs }.thenBy { it.name }
            )
            SortMode.MAH_ASC -> filtered.sortedWith(
                compareBy<ConsumerAgg> { it.mah }.thenByDescending { it.bgMs }.thenBy { it.name }
            )
            SortMode.BG_DESC -> filtered.sortedWith(
                compareByDescending<ConsumerAgg> { it.bgMs }.thenByDescending { it.mah }.thenBy { it.name }
            )
            SortMode.NAME -> filtered.sortedWith(
                compareBy<ConsumerAgg> { it.name.lowercase() }.thenByDescending { it.mah }
            )
        }
        adapter.submit(sorted)
        val totalMah = sorted.sumOf { it.mah }
        summary.text = if (sorted.isEmpty()) "" else "Итого: ${Fmt.n1(totalMah)} мАч · ${sorted.size} поз."
    }

    private inner class ConsumerAdapter : BaseAdapter() {
        private var items: List<ConsumerAgg> = emptyList()
        private var total = 0.0

        fun submit(list: List<ConsumerAgg>) {
            items = list
            total = list.sumOf { it.mah }
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val c = items[position]
            val root = LinearLayout(act)
            root.orientation = HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.background = roundedDrawable(Palette.CARD, 14f, Palette.STROKE, 1f)
            root.setPadding(dp(12f), dp(10f), dp(12f), dp(10f))

            val dot = View(act)
            dot.background = ovalDrawable(Palette.category(c.category))
            val dotLp = LinearLayout.LayoutParams(dp(8f), dp(8f))
            dotLp.rightMargin = dp(10f)
            root.addView(dot, dotLp)

            val mid = LinearLayout(act)
            mid.orientation = VERTICAL
            val name = act.tv(c.name, 14f, Palette.TEXT, medium = true)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            mid.addView(name)
            val subText = buildString {
                append(Cat.label(c.category))
                if (c.breakdown.isNotBlank()) append(" · ").append(c.breakdown)
            }
            val sub = act.tv(subText, 11.5f, Palette.DIM)
            sub.maxLines = 2
            sub.ellipsize = TextUtils.TruncateAt.END
            sub.setPadding(0, dp(3f), 0, 0)
            mid.addView(sub)
            root.addView(mid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val right = LinearLayout(act)
            right.orientation = VERTICAL
            right.gravity = Gravity.END
            val mahTv = act.tv(if (c.mah >= 0.005) Fmt.n1(c.mah) + " мАч" else "—", 14f, Palette.TEXT, bold = true)
            mahTv.gravity = Gravity.END
            right.addView(mahTv)
            if (total > 0.0 && c.mah > 0.0) {
                val sh = act.tv(Fmt.n1(c.mah / total * 100.0) + "%", 11.5f, Palette.ACCENT, medium = true)
                sh.gravity = Gravity.END
                sh.setPadding(0, dp(2f), 0, 0)
                right.addView(sh)
            }
            if (c.bgMs > 0L) {
                val bg = act.tv("⏱ " + Fmt.durShort(c.bgMs), 11f, Palette.DIM)
                bg.gravity = Gravity.END
                bg.setPadding(0, dp(2f), 0, 0)
                right.addView(bg)
            }
            val rlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            rlp.leftMargin = dp(8f)
            root.addView(right, rlp)
            return root
        }
    }
}
