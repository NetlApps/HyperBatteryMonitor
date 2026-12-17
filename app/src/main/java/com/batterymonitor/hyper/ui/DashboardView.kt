package com.batterymonitor.hyper.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.MainActivity
import com.batterymonitor.hyper.collect.DumpStatus
import com.batterymonitor.hyper.model.BatteryReading
import com.batterymonitor.hyper.model.SnapshotRow
import kotlin.math.roundToInt

interface DashActions {
    fun onToggleService()
    fun onPermissionAction(kind: String)
}

/** First tab: live battery hero, metrics, top consumers and service status. */
class DashboardView(
    private val act: MainActivity,
    private val actions: DashActions
) : ScrollView(act) {

    private val content = LinearLayout(act)

    // hero
    private val tvMa: TextView
    private val tvMaUnit: TextView
    private val tvHeroSub: TextView
    private val tvLevel: TextView
    private val tvMode: TextView

    // service
    private val dotService: View
    private val tvService: TextView
    private val btnService: TextView
    private val tvSource: TextView

    // metrics
    private val tvSot: TextView
    private val tvDeep: TextView
    private val tvRate: TextView
    private val tvVolt: TextView
    private val tvCap: TextView
    private val tvNet: TextView
    private val tvNetSub: TextView

    // top cards
    private val tvTopName: TextView
    private val tvTopMah: TextView
    private val tvWakelock: TextView
    private val tvLast: TextView

    init {
        isFillViewport = true
        setBackgroundColor(Palette.BG)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(12f), dp(10f), dp(12f), dp(90f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // ---------------- hero card ----------------
        val hero = act.cardContainer()
        val heroTop = LinearLayout(act)
        heroTop.orientation = LinearLayout.HORIZONTAL
        heroTop.gravity = Gravity.CENTER_VERTICAL

        val maRow = LinearLayout(act)
        maRow.orientation = LinearLayout.HORIZONTAL
        maRow.gravity = Gravity.BOTTOM
        tvMa = act.tv("—", 46f, Palette.TEXT, bold = true)
        tvMaUnit = act.tv(" мА", 17f, Palette.DIM, medium = true)
        tvMaUnit.setPadding(0, 0, 0, dp(8f))
        maRow.addView(tvMa)
        maRow.addView(tvMaUnit)

        val heroLeft = LinearLayout(act)
        heroLeft.orientation = LinearLayout.VERTICAL
        heroLeft.addView(act.tv("ТЕКУЩИЙ ТОК", 10.5f, Palette.DIM, medium = true))
        heroLeft.addView(maRow)
        tvHeroSub = act.tv("— Вт · —°C · — В", 12.5f, Palette.DIM)
        tvHeroSub.setPadding(0, dp(4f), 0, 0)
        heroLeft.addView(tvHeroSub)

        val heroRight = LinearLayout(act)
        heroRight.orientation = LinearLayout.VERTICAL
        heroRight.gravity = Gravity.END
        tvLevel = act.tv("—%", 22f, Palette.ACCENT, bold = true)
        tvLevel.setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
        tvLevel.gravity = Gravity.CENTER
        heroRight.addView(tvLevel)
        tvMode = act.tv("—", 12f, Palette.DIM, medium = true)
        tvMode.setPadding(0, dp(8f), 0, 0)
        tvMode.gravity = Gravity.END
        heroRight.addView(tvMode)

        heroTop.addView(heroLeft, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        heroTop.addView(heroRight, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        hero.addView(heroTop)

        val divider = View(act)
        divider.setBackgroundColor(Palette.STROKE)
        val divLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
        divLp.topMargin = dp(12f)
        divLp.bottomMargin = dp(10f)
        hero.addView(divider, divLp)

        val serviceRow = LinearLayout(act)
        serviceRow.orientation = LinearLayout.HORIZONTAL
        serviceRow.gravity = Gravity.CENTER_VERTICAL
        dotService = View(act)
        val dotLp = LinearLayout.LayoutParams(dp(9f), dp(9f))
        dotLp.rightMargin = dp(8f)
        dotService.layoutParams = dotLp
        serviceRow.addView(dotService, dotLp)
        tvService = act.tv("Мониторинг остановлен", 13.5f, Palette.TEXT, medium = true)
        serviceRow.addView(tvService, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnService = act.tv("Запустить", 13f, Palette.BG, bold = true)
        btnService.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        btnService.gravity = Gravity.CENTER
        btnService.setOnClickListener { actions.onToggleService() }
        serviceRow.addView(btnService)
        hero.addView(serviceRow)

        tvSource = act.tv("Источник: —", 11.5f, Palette.DIM)
        tvSource.setPadding(0, dp(8f), 0, 0)
        hero.addView(tvSource)
        addCard(hero)

        // ---------------- metrics ----------------
        val row1 = LinearLayout(act)
        row1.orientation = LinearLayout.HORIZONTAL
        val cSot = metricCard("Экран (SoT)", "—")
        val cDeep = metricCard("Deep Sleep", "—")
        tvSot = cSot.second
        tvDeep = cDeep.second
        addWeighted(row1, cSot.first, cDeep.first)
        addCard(row1)

        val row2 = LinearLayout(act)
        row2.orientation = LinearLayout.HORIZONTAL
        val cRate = metricCard("Скорость разряда", "—")
        val cVolt = metricCard("Напряжение", "—")
        tvRate = cRate.second
        tvVolt = cVolt.second
        addWeighted(row2, cRate.first, cVolt.first)
        addCard(row2)

        val row3 = LinearLayout(act)
        row3.orientation = LinearLayout.HORIZONTAL
        val cCap = metricCard("Ёмкость (оценка)", "—")
        val cNet = metricCard("Сеть / сигнал", "—")
        tvCap = cCap.second
        tvNet = cNet.second
        tvNetSub = act.tv("", 11.5f, Palette.DIM)
        tvNetSub.setPadding(0, dp(3f), 0, 0)
        cNet.first.addView(tvNetSub)
        addWeighted(row3, cCap.first, cNet.first)
        addCard(row3)

        // ---------------- top cards ----------------
        val topCard = act.cardContainer()
        topCard.addView(act.tv("ГЛАВНЫЙ ПОТРЕБИТЕЛЬ (С ЗАРЯДКИ)", 10.5f, Palette.DIM, medium = true))
        val topRow = LinearLayout(act)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.CENTER_VERTICAL
        tvTopName = act.tv("—", 16f, Palette.TEXT, bold = true)
        tvTopName.setPadding(0, dp(6f), 0, 0)
        tvTopMah = act.tv("", 13f, Palette.ACCENT, medium = true)
        tvTopMah.setPadding(dp(8f), dp(6f), 0, 0)
        topRow.addView(tvTopName, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(tvTopMah)
        topCard.addView(topRow)
        addCard(topCard)

        val wlCard = act.cardContainer()
        wlCard.addView(act.tv("ГЛАВНЫЙ WAKELOCK", 10.5f, Palette.DIM, medium = true))
        tvWakelock = act.tv("—", 13.5f, Palette.TEXT, medium = true)
        tvWakelock.setPadding(0, dp(6f), 0, 0)
        wlCard.addView(tvWakelock)
        addCard(wlCard)

        val lastCard = act.cardContainer()
        lastCard.addView(act.tv("ПОСЛЕДНИЙ СРЕЗ", 10.5f, Palette.DIM, medium = true))
        tvLast = act.tv("Срезов ещё нет", 12.5f, Palette.TEXT)
        tvLast.setPadding(0, dp(6f), 0, 0)
        lastCard.addView(tvLast)
        addCard(lastCard)

        // Permissions, HyperOS hints and manual OTA updates live in the "Настройки" tab.
        render(null, null, null, false, "", "")
    }

    // ------------------------------------------------------------ building helpers

    private fun addCard(v: View) {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(9f)
        content.addView(v, lp)
    }

    private fun addWeighted(row: LinearLayout, left: View, right: View) {
        val lp1 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        val lp2 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        lp2.leftMargin = dp(9f)
        row.addView(left, lp1)
        row.addView(right, lp2)
    }

    private fun metricCard(title: String, initial: String): Pair<LinearLayout, TextView> {
        val c = act.cardContainer()
        c.addView(act.tv(title.uppercase(), 10.5f, Palette.DIM, medium = true))
        val v = act.tv(initial, 19f, Palette.TEXT, bold = true)
        v.setPadding(0, dp(7f), 0, 0)
        c.addView(v)
        return Pair(c, v)
    }

    // ------------------------------------------------------------ rendering

    fun render(
        reading: BatteryReading?,
        snap: SnapshotRow?,
        status: DumpStatus?,
        serviceRunning: Boolean,
        lastDumpError: String,
        lastSource: String
    ) {
        val level = reading?.level ?: snap?.level ?: 0
        val curKnown = (reading != null && reading.currentKnown) || (snap != null && snap.currentMa > 0.0)
        val current = if (reading != null && reading.currentKnown) reading.currentMa else snap?.currentMa ?: 0.0
        val temp = reading?.tempC?.takeIf { it > 0.0 } ?: snap?.tempC ?: 0.0
        val power = reading?.powerW?.takeIf { it > 0.0 } ?: snap?.powerW ?: 0.0
        val voltage = reading?.voltageV?.takeIf { it > 0.0 } ?: snap?.voltageV ?: 0.0
        val charging = reading?.charging ?: snap?.charging ?: false
        val capacity = reading?.capacityMah?.takeIf { it > 0.0 } ?: snap?.capacityMah ?: 0.0

        // hero
        tvMa.text = if (curKnown) current.roundToInt().toString() else "—"
        tvMaUnit.text = if (curKnown) " мА" else ""
        tvMa.setTextColor(if (charging) Palette.ACCENT else Palette.TEXT)
        tvHeroSub.text = buildString {
            append(if (power > 0.0) Fmt.n2(power) + " Вт" else "— Вт")
            append(" · ").append(if (temp > 0.0) Fmt.n1(temp) + "°C" else "—°C")
            append(" · ").append(if (voltage > 0.0) Fmt.n2(voltage) + " В" else "— В")
        }
        tvLevel.text = "$level%"
        if (charging) {
            tvLevel.background = roundedDrawable(Palette.ACCENT, 12f)
            tvLevel.setTextColor(Palette.BG)
        } else {
            tvLevel.background = roundedDrawable(Palette.CHIP_BG, 12f, Palette.ACCENT, 1.5f)
            tvLevel.setTextColor(Palette.ACCENT)
        }
        val srcName = reading?.chargeSource ?: snap?.chargeSource ?: ""
        tvMode.text = if (charging) "⚡ Зарядка" + if (srcName.isNotBlank() && srcName != "—") " · $srcName" else " · —"
        else "Разряд"
        tvMode.setTextColor(if (charging) Palette.ACCENT else Palette.DIM)

        // service
        dotService.background = ovalDrawable(if (serviceRunning) Palette.ACCENT else Palette.DIM)
        tvService.text = if (serviceRunning) "Служба мониторинга работает" else "Мониторинг остановлен"
        btnService.text = if (serviceRunning) "Остановить" else "Запустить"
        if (serviceRunning) {
            btnService.setTextColor(Palette.DANGER)
            btnService.background = roundedDrawable(Palette.CHIP_BG, 10f, Palette.STROKE, 1f)
        } else {
            btnService.setTextColor(Palette.BG)
            btnService.background = roundedDrawable(Palette.ACCENT, 10f)
        }
        val st = status
        val srcLine = buildString {
            append("Источник: ").append(st?.label ?: if (lastSource == "base") "только базовый уровень" else lastSource)
            if (st?.extendedAvailable != true && lastDumpError.isNotBlank()) {
                append(" · ").append(lastDumpError)
            }
        }
        tvSource.text = srcLine
        tvSource.setTextColor(if (st?.extendedAvailable == true) Palette.ACCENT else Palette.DIM)

        // metrics
        tvSot.text = if (snap != null) Fmt.dur(snap.sotMs) else "—"
        tvDeep.text = if (snap != null) Fmt.n1(snap.deepSleepPct) + "%" else "—"
        val rate = snap?.dischargeRatePctH ?: 0.0
        tvRate.text = when {
            snap == null -> "—"
            rate < 0.0 -> "▲ " + Fmt.n2(-rate) + " %/ч"
            else -> "▼ " + Fmt.n2(rate) + " %/ч"
        }
        tvRate.setTextColor(
            when {
                snap == null -> Palette.TEXT
                rate < 0.0 -> Palette.ACCENT
                rate >= 10.0 -> Palette.DANGER
                rate >= 6.0 -> Palette.WARN
                else -> Palette.TEXT
            }
        )
        tvVolt.text = if (voltage > 0.0) Fmt.n2(voltage) + " В" else "—"
        tvCap.text = if (capacity > 0.0) Fmt.n1(capacity) + " мАч" else "—"

        val net = reading?.networkType ?: snap?.networkType ?: "—"
        tvNet.text = net
        val op = reading?.networkOperator?.takeIf { it.isNotBlank() } ?: snap?.networkOperator ?: ""
        val sig = when {
            reading?.wifi == true -> ""
            reading?.signalDbm != null -> "${reading.signalDbm} дБм"
            reading != null && reading.signalLevel >= 0 -> "${reading.signalLevel}/4"
            else -> ""
        }
        val netSub = listOf(op, sig).filter { it.isNotBlank() }.joinToString(" · ")
        tvNetSub.text = if (netSub.isBlank()) " " else netSub

        // top cards
        tvTopName.text = snap?.topConsumer?.takeIf { it.isNotBlank() } ?: "—"
        tvTopMah.text = if (snap != null && snap.topConsumerMah > 0.0) Fmt.n1(snap.topConsumerMah) + " мАч" else ""
        tvWakelock.text = snap?.topWakelock?.takeIf { it.isNotBlank() } ?: "—"
        tvLast.text = if (snap != null) {
            "${Fmt.full(snap.ts)} · ${Fmt.relative(snap.ts)} · источник: ${if (snap.source == "base") "базовый" else snap.source}"
        } else {
            "Срезов ещё нет — запустите мониторинг"
        }
    }
}
