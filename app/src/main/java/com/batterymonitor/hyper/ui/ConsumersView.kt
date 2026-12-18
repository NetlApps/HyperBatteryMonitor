package com.batterymonitor.hyper.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.MainActivity
import com.batterymonitor.hyper.R
import com.batterymonitor.hyper.collect.PackageResolver
import com.batterymonitor.hyper.model.Cat
import com.batterymonitor.hyper.model.ConsumerAgg
import com.batterymonitor.hyper.model.Period
import com.batterymonitor.hyper.model.SortMode
import kotlin.math.roundToInt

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
    private var capacityMah: Double = 5000.0
    private val iconCache = HashMap<String, Drawable?>()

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

    fun setData(list: List<ConsumerAgg>, batteryCapacityMah: Double) {
        capacityMah = if (batteryCapacityMah > 0.0) batteryCapacityMah else 5000.0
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
        adapter.submit(sorted, capacityMah)
        val totalMah = sorted.sumOf { it.mah }
        summary.text = if (sorted.isEmpty()) "" else {
            val pct = if (capacityMah > 0.0) totalMah / capacityMah * 100.0 else 0.0
            "Итого: ${Fmt.n1(totalMah)} мАч (${fmtPct(pct)} ёмкости АКБ) · ${sorted.size} поз."
        }
    }

    private fun fmtPct(pct: Double): String = when {
        pct >= 10.0 -> String.format(java.util.Locale.US, "%.1f%%", pct)
        pct >= 1.0 -> String.format(java.util.Locale.US, "%.2f%%", pct)
        pct > 0.0 -> String.format(java.util.Locale.US, "%.3f%%", pct)
        else -> "0%"
    }

    private fun iconFor(c: ConsumerAgg): Drawable? {
        val cacheKey = when {
            c.key.startsWith("u:") -> "uid:${c.uid}"
            c.key.startsWith("c:") -> "comp:${c.key}"
            else -> "cat:${c.category}:${c.key}"
        }
        if (iconCache.containsKey(cacheKey)) return iconCache[cacheKey]
        val d = loadIcon(c)
        iconCache[cacheKey] = d
        return d
    }

    private fun loadIcon(c: ConsumerAgg): Drawable? {
        val pm = act.packageManager
        try {
            if (c.key.startsWith("u:") && c.uid >= 0) {
                val pkg = PackageResolver.resolveUid(act, c.uid).packageName
                if (!pkg.isNullOrBlank()) {
                    return pm.getApplicationIcon(pkg)
                }
                // System UIDs without a package icon: use generic app icon.
                if (c.uid in 0..9999) return act.getDrawable(R.drawable.ic_stat_battery)
            }
            if (c.key.startsWith("c:")) {
                return act.getDrawable(R.drawable.ic_stat_battery)
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private inner class ConsumerAdapter : BaseAdapter() {
        private var items: List<ConsumerAgg> = emptyList()
        private var total = 0.0
        private var cap = 5000.0

        fun submit(list: List<ConsumerAgg>, capacityMah: Double) {
            items = list
            total = list.sumOf { it.mah }
            cap = if (capacityMah > 0.0) capacityMah else 5000.0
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
            root.setPadding(dp(10f), dp(10f), dp(12f), dp(10f))

            val icon = iconFor(c)
            val iconView = ImageView(act)
            iconView.scaleType = ImageView.ScaleType.FIT_CENTER
            if (icon != null) {
                iconView.setImageDrawable(icon)
                iconView.clearColorFilter()
            } else {
                iconView.setImageDrawable(ovalDrawable(Palette.category(c.category)))
            }
            val iconLp = LinearLayout.LayoutParams(dp(34f), dp(34f))
            iconLp.rightMargin = dp(10f)
            root.addView(iconView, iconLp)

            val mid = LinearLayout(act)
            mid.orientation = VERTICAL
            val name = act.tv(c.name, 14f, Palette.TEXT, medium = true)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            mid.addView(name)

            val pctOfBattery = if (cap > 0.0) c.mah / cap * 100.0 else 0.0
            val pctOfTotal = if (total > 0.0) c.mah / total * 100.0 else 0.0
            val subText = buildString {
                append(Cat.label(c.category))
                if (c.mah >= 0.005) {
                    append(" · ").append(Fmt.n1(c.mah)).append(" мАч")
                }
                if (c.bgMs > 0L) {
                    append(" · ⏱ ").append(Fmt.durShort(c.bgMs))
                }
                if (c.breakdown.isNotBlank()) append(" · ").append(c.breakdown)
            }
            val sub = act.tv(subText, 11.5f, Palette.DIM)
            sub.maxLines = 2
            sub.ellipsize = TextUtils.TruncateAt.END
            sub.setPadding(0, dp(3f), 0, 0)
            mid.addView(sub)

            // Small visual share bar (share of selected list total).
            val barTrack = FrameLayout(act)
            barTrack.background = roundedDrawable(Palette.CHIP_BG, 3f)
            val barFill = View(act)
            val fillColor = Palette.category(c.category)
            barFill.background = roundedDrawable(fillColor, 3f)
            val fillWidth = (dp(120f) * (pctOfTotal / 100.0).coerceIn(0.0, 1.0)).roundToInt().coerceAtLeast(if (c.mah > 0.005) dp(2f) else 0)
            barTrack.addView(barFill, FrameLayout.LayoutParams(fillWidth, FrameLayout.LayoutParams.MATCH_PARENT))
            val barLp = LinearLayout.LayoutParams(dp(120f), dp(4f))
            barLp.topMargin = dp(6f)
            mid.addView(barTrack, barLp)

            root.addView(mid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val right = LinearLayout(act)
            right.orientation = VERTICAL
            right.gravity = Gravity.END
            val pctTv = act.tv(if (c.mah >= 0.005) fmtPct(pctOfBattery) else "—", 15f, Palette.TEXT, bold = true)
            pctTv.gravity = Gravity.END
            right.addView(pctTv)
            val hint = act.tv("от ёмкости", 10.5f, Palette.DIM)
            hint.gravity = Gravity.END
            hint.setPadding(0, dp(1f), 0, 0)
            right.addView(hint)
            if (total > 0.0 && c.mah > 0.0) {
                val sh = act.tv(Fmt.n1(pctOfTotal) + "% списка", 10.5f, Palette.ACCENT, medium = true)
                sh.gravity = Gravity.END
                sh.setPadding(0, dp(4f), 0, 0)
                right.addView(sh)
            }
            val rlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            rlp.leftMargin = dp(8f)
            root.addView(right, rlp)
            return root
        }
    }
}
