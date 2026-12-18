package com.batterymonitor.hyper.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.batterymonitor.hyper.BuildConfig
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.MainActivity
import com.batterymonitor.hyper.collect.DumpStatus
import com.batterymonitor.hyper.collect.UsageCollector
import com.batterymonitor.hyper.update.UpdatePhase
import com.batterymonitor.hyper.update.UpdateState

/**
 * Fourth tab. The first item is the manual GitHub update check (never runs in background);
 * below it are permissions, HyperOS hints and ADB/Shizuku instructions.
 */
class SettingsView(private val act: MainActivity) : ScrollView(act) {

    private val content = LinearLayout(act)

    // update card
    private val tvUpdateVersion: TextView
    private val tvUpdateStatus: TextView
    private val pbUpdate: ProgressBar
    private val btnUpdatePrimary: TextView
    private val btnUpdateNotes: TextView

    // permission rows
    private val stNotif: TextView
    private val actNotif: TextView
    private val stBattery: TextView
    private val actBattery: TextView
    private val stUsage: TextView
    private val actUsage: TextView
    private val stPhone: TextView
    private val actPhone: TextView
    private val stExtended: TextView
    private val actExtended: TextView

    init {
        isFillViewport = true
        setBackgroundColor(Palette.BG)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(12f), dp(10f), dp(12f), dp(90f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // ---------------- 1. update card ----------------
        val upd = act.cardContainer()
        val updTop = LinearLayout(act)
        updTop.orientation = LinearLayout.HORIZONTAL
        updTop.gravity = Gravity.CENTER_VERTICAL
        updTop.addView(
            act.tv("ОБНОВЛЕНИЯ", 10.5f, Palette.DIM, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        tvUpdateVersion = act.tv("v${BuildConfig.VERSION_NAME}", 11f, Palette.ACCENT, bold = true)
        tvUpdateVersion.setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
        tvUpdateVersion.background = roundedDrawable(Palette.CHIP_BG, 8f, Palette.STROKE, 1f)
        updTop.addView(tvUpdateVersion)
        upd.addView(updTop)

        val updTitle = act.tv("Проверка обновлений", 16f, Palette.TEXT, bold = true)
        updTitle.setPadding(0, dp(8f), 0, 0)
        upd.addView(updTitle)

        val updSub = act.tv(
            "Только вручную: приложение никогда не проверяет обновления само и не тратит заряд на фоновые запросы. " +
                "Кнопка ниже обращается к GitHub Releases (${BuildConfig.UPDATE_REPO}) только по вашему нажатию.",
            11.5f, Palette.DIM
        )
        updSub.setLineSpacing(dp(2f).toFloat(), 1f)
        updSub.setPadding(0, dp(4f), 0, 0)
        upd.addView(updSub)

        pbUpdate = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
        pbUpdate.max = 100
        pbUpdate.progressTintList = ColorStateList.valueOf(Palette.ACCENT)
        pbUpdate.progressBackgroundTintList = ColorStateList.valueOf(Palette.CHIP_BG)
        pbUpdate.visibility = View.GONE
        val pbLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f))
        pbLp.topMargin = dp(11f)
        upd.addView(pbUpdate, pbLp)

        tvUpdateStatus = act.tv("", 12.5f, Palette.DIM)
        tvUpdateStatus.setLineSpacing(dp(2f).toFloat(), 1f)
        tvUpdateStatus.setPadding(0, dp(9f), 0, 0)
        upd.addView(tvUpdateStatus)

        val updBtnRow = LinearLayout(act)
        updBtnRow.orientation = LinearLayout.HORIZONTAL
        updBtnRow.gravity = Gravity.CENTER_VERTICAL

        btnUpdatePrimary = act.tv("Проверить обновление", 13f, Palette.BG, bold = true)
        btnUpdatePrimary.setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        btnUpdatePrimary.gravity = Gravity.CENTER
        btnUpdatePrimary.setOnClickListener { act.onUpdatePrimary() }

        btnUpdateNotes = act.tv("Что нового", 12f, Palette.TEXT, bold = true)
        btnUpdateNotes.setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        btnUpdateNotes.gravity = Gravity.CENTER
        btnUpdateNotes.background = roundedDrawable(Palette.CHIP_BG, 10f, Palette.STROKE, 1f)
        btnUpdateNotes.setOnClickListener { act.onUpdateNotes() }

        updBtnRow.addView(btnUpdatePrimary, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val notesLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        notesLp.leftMargin = dp(8f)
        updBtnRow.addView(btnUpdateNotes, notesLp)

        val updBtnLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        updBtnLp.topMargin = dp(11f)
        upd.addView(updBtnRow, updBtnLp)
        addCard(upd)

        // ---------------- 2. permissions card ----------------
        val permCard = act.cardContainer()
        permCard.addView(act.tv("Разрешения и доступ", 15f, Palette.TEXT, bold = true))
        val permSub = act.tv(
            "Без прав DUMP или Shizuku работает только базовый уровень (ток, температура, сеть, SoT).",
            11.5f, Palette.DIM
        )
        permSub.setPadding(0, dp(3f), 0, dp(4f))
        permCard.addView(permSub)

        val holder = LinearLayout(act)
        holder.orientation = LinearLayout.VERTICAL
        stNotif = act.tv("", 11.5f, Palette.DIM)
        actNotif = permAction("Разрешить") { act.onPermissionAction("notif") }
        holder.addView(permRow("Тихие уведомления", stNotif, actNotif))
        holder.addView(permDivider())
        stBattery = act.tv("", 11.5f, Palette.DIM)
        actBattery = permAction("Включить") { act.onPermissionAction("battery") }
        holder.addView(permRow("Игнорирование оптимизации батареи", stBattery, actBattery))
        holder.addView(permDivider())
        stUsage = act.tv("", 11.5f, Palette.DIM)
        actUsage = permAction("Открыть") { act.onPermissionAction("usage") }
        holder.addView(permRow("Доступ к статистике использования (SoT)", stUsage, actUsage))
        holder.addView(permDivider())
        stPhone = act.tv("", 11.5f, Palette.DIM)
        actPhone = permAction("Разрешить") { act.onPermissionAction("phone") }
        holder.addView(permRow("Телефон (тип сети и сигнал)", stPhone, actPhone))
        holder.addView(permDivider())
        stExtended = act.tv("", 11.5f, Palette.DIM)
        actExtended = permAction("Как включить") { act.onPermissionAction("shizuku") }
        holder.addView(permRow("Расширенные данные dumpsys (мАч по железу и приложениям)", stExtended, actExtended))
        permCard.addView(holder)

        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        val btnAppInfo = act.pillButton("Настройки приложения", small = true) { act.onPermissionAction("appinfo") }
        val btnAuto = act.pillButton("Автозапуск HyperOS", small = true) { act.onPermissionAction("autostart") }
        val btnRowLp1 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        val btnRowLp2 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        btnRowLp2.leftMargin = dp(8f)
        btnRow.addView(btnAppInfo, btnRowLp1)
        btnRow.addView(btnAuto, btnRowLp2)
        val btnRowLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        btnRowLp.topMargin = dp(10f)
        permCard.addView(btnRow, btnRowLp)

        val advice = act.tv(
            "HyperOS: Настройки → Приложения → Battery Monitor → Автозапуск; в «Недавних» закрепите карточку (замок). " +
                "Отключите для приложения экономию батареи и «Сон приложений».",
            11f, Palette.DIM
        )
        advice.setLineSpacing(dp(2f).toFloat(), 1f)
        advice.setPadding(0, dp(10f), 0, 0)
        permCard.addView(advice)
        addCard(permCard)

        // ---------------- 3. extended access hint card ----------------
        val hintCard = act.cardContainer()
        hintCard.addView(act.tv("Как выдать расширенные права", 13f, Palette.TEXT, bold = true))
        val hint = act.tv(
            "Вариант 1 (ADB, без root):\n" +
                "adb shell pm grant com.batterymonitor.hyper android.permission.DUMP\n" +
                "adb shell appops set com.batterymonitor.hyper GET_USAGE_STATS allow\n\n" +
                "Вариант 2: установить Shizuku, запустить его через ADB и нажать «Запросить» в строке dumpsys.\n\n" +
                "После выдачи прав нажмите «Запустить» на дашборде — приложение само снимет dumpsys batterystats и power.",
            11.5f, Palette.DIM
        )
        hint.setLineSpacing(dp(2f).toFloat(), 1f)
        hint.setPadding(0, dp(6f), 0, 0)
        hint.setTextIsSelectable(true)
        hintCard.addView(hint)
        addCard(hintCard)

        render(UpdateState(), null)
    }

    // ------------------------------------------------------------ building helpers

    private fun addCard(v: View) {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(9f)
        content.addView(v, lp)
    }

    private fun permAction(text: String, onClick: () -> Unit): TextView {
        val t = act.tv(text, 11.5f, Palette.TEXT, bold = true)
        t.setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        t.background = roundedDrawable(Palette.CHIP_BG, 9f, Palette.STROKE, 1f)
        t.isClickable = true
        t.setOnClickListener { onClick() }
        return t
    }

    private fun permRow(title: String, status: TextView, action: TextView): LinearLayout {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(8f), 0, dp(8f))
        val left = LinearLayout(act)
        left.orientation = LinearLayout.VERTICAL
        left.addView(act.tv(title, 13f, Palette.TEXT))
        status.setPadding(0, dp(3f), 0, 0)
        left.addView(status)
        row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.leftMargin = dp(8f)
        row.addView(action, lp)
        return row
    }

    private fun permDivider(): View {
        val v = View(act)
        v.setBackgroundColor(Palette.STROKE)
        v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
        return v
    }

    // ------------------------------------------------------------ rendering

    fun render(update: UpdateState, status: DumpStatus?) {
        renderUpdate(update)
        renderPermissions(status)
    }

    fun renderUpdate(update: UpdateState) {
        val info = update.info
        pbUpdate.visibility = if (update.phase == UpdatePhase.DOWNLOADING) View.VISIBLE else View.GONE
        if (update.phase == UpdatePhase.DOWNLOADING) {
            if (update.totalBytes > 0L) {
                pbUpdate.isIndeterminate = false
                pbUpdate.progress = update.progressPct.coerceIn(0, 100)
            } else {
                pbUpdate.isIndeterminate = true
            }
        }
        when (update.phase) {
            UpdatePhase.IDLE -> {
                tvUpdateStatus.text =
                    "Проверка ещё не выполнялась. Нажмите «Проверить обновление» — запрос к GitHub уйдёт только по вашему действию."
                tvUpdateStatus.setTextColor(Palette.DIM)
                styleUpdateButton(btnUpdatePrimary, "Проверить обновление", accent = true, enabled = true)
            }
            UpdatePhase.CHECKING -> {
                tvUpdateStatus.text = "Проверяем GitHub Releases…"
                tvUpdateStatus.setTextColor(Palette.DIM)
                styleUpdateButton(btnUpdatePrimary, "Проверка…", accent = false, enabled = false)
            }
            UpdatePhase.UP_TO_DATE -> {
                tvUpdateStatus.text = buildString {
                    append("Установлена последняя версия")
                    if (!info?.versionName.isNullOrBlank()) append(" · релиз ${info?.versionName}")
                    if (update.message.isNotBlank()) append("\n").append(update.message)
                }
                tvUpdateStatus.setTextColor(Palette.ACCENT)
                styleUpdateButton(btnUpdatePrimary, "Проверить обновление", accent = true, enabled = true)
            }
            UpdatePhase.AVAILABLE -> {
                tvUpdateStatus.text = buildString {
                    append("Доступно обновление ${info?.versionName ?: ""}")
                    if (info != null && info.apkSize > 0L) append(" · ${Fmt.bytes(info.apkSize)}")
                    if (info != null) {
                        append("\nПроверка при установке: подпись")
                        if (!info.sha256.isNullOrBlank()) append(" + SHA-256") else append(" (SHA-256 в релизе не указан)")
                    }
                    if (update.message.isNotBlank()) append("\n").append(update.message)
                }
                tvUpdateStatus.setTextColor(Palette.BLUE)
                styleUpdateButton(btnUpdatePrimary, "Скачать и установить", accent = true, enabled = true)
            }
            UpdatePhase.DOWNLOADING -> {
                val total = if (update.totalBytes > 0L) update.totalBytes else info?.apkSize ?: 0L
                tvUpdateStatus.text = if (total > 0L) {
                    "Загрузка… ${update.progressPct}% · ${Fmt.bytes(update.downloadedBytes)} из ${Fmt.bytes(total)}"
                } else {
                    "Загрузка… ${Fmt.bytes(update.downloadedBytes)}"
                }
                tvUpdateStatus.setTextColor(Palette.BLUE)
                styleUpdateButton(btnUpdatePrimary, "Загрузка…", accent = false, enabled = false)
            }
            UpdatePhase.READY_TO_INSTALL -> {
                tvUpdateStatus.text = update.message.ifBlank {
                    val hashNote = if (info?.sha256?.isNotBlank() == true) " (подпись и SHA-256 подтверждены)" else " (подпись подтверждена)"
                    "Загружено и проверено$hashNote. Нажмите «Открыть установщик»."
                }
                tvUpdateStatus.setTextColor(Palette.ACCENT)
                styleUpdateButton(btnUpdatePrimary, "Открыть установщик", accent = true, enabled = true)
            }
            UpdatePhase.NEED_PERMISSION -> {
                tvUpdateStatus.text = update.message.ifBlank {
                    "Разрешите установку неизвестных приложений для Battery Monitor и вернитесь в приложение."
                }
                tvUpdateStatus.setTextColor(Palette.WARN)
                styleUpdateButton(btnUpdatePrimary, "Разрешить установку", accent = true, enabled = true)
            }
            UpdatePhase.ERROR -> {
                tvUpdateStatus.text = update.message.ifBlank { "Не удалось проверить обновления" }
                tvUpdateStatus.setTextColor(Palette.DANGER)
                styleUpdateButton(btnUpdatePrimary, "Проверить снова", accent = true, enabled = true)
            }
        }
        btnUpdateNotes.visibility =
            if (info != null && info.notes.isNotBlank() && update.phase != UpdatePhase.IDLE) View.VISIBLE else View.GONE
    }

    private fun styleUpdateButton(tv: TextView, text: String, accent: Boolean, enabled: Boolean) {
        tv.text = text
        tv.isEnabled = enabled
        tv.isClickable = enabled
        tv.alpha = if (enabled) 1f else 0.5f
        tv.setTextColor(if (accent) Palette.BG else Palette.TEXT)
        tv.background = if (accent) roundedDrawable(Palette.ACCENT, 10f)
        else roundedDrawable(Palette.CHIP_BG, 10f, Palette.STROKE, 1f)
    }

    private fun renderPermissions(status: DumpStatus?) {
        val notifOk = act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val batteryOk = act.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(act.packageName) == true
        val usageOk = UsageCollector.hasUsageAccess(act)
        val phoneOk = act.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

        setStatus(stNotif, notifOk, "Разрешено", "Не разрешено — уведомление может быть скрыто")
        actNotif.visibility = if (notifOk) View.GONE else View.VISIBLE
        setStatus(stBattery, batteryOk, "Разрешено — система не усыпляет службу", "Не разрешено — HyperOS может остановить службу")
        actBattery.visibility = if (batteryOk) View.GONE else View.VISIBLE
        setStatus(stUsage, usageOk, "Разрешено — SoT по системным событиям", "Не разрешено — SoT считается по broadcast")
        actUsage.visibility = if (usageOk) View.GONE else View.VISIBLE
        setStatus(stPhone, phoneOk, "Разрешено", "Не разрешено — тип сети 5G/4G недоступен")
        actPhone.visibility = if (phoneOk) View.GONE else View.VISIBLE

        val extOk = status?.extendedAvailable == true
        val extText = status?.label ?: "только базовый уровень"
        stExtended.text = extText
        stExtended.setTextColor(if (extOk) Palette.ACCENT else Palette.WARN)
        if (extOk) {
            actExtended.visibility = View.GONE
        } else {
            actExtended.visibility = View.VISIBLE
            val needRequest = status != null && status.shizukuBinder && !status.shizukuPermission
            actExtended.text = if (needRequest) "Запросить" else "Как включить"
        }
    }

    private fun setStatus(tv: TextView, ok: Boolean, okText: String, badText: String) {
        tv.text = if (ok) okText else badText
        tv.setTextColor(if (ok) Palette.ACCENT else Palette.WARN)
    }
}
