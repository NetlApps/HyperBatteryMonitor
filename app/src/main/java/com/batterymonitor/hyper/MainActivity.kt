package com.batterymonitor.hyper

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.batterymonitor.hyper.collect.BatteryReader
import com.batterymonitor.hyper.collect.Collector
import com.batterymonitor.hyper.collect.DumpExecutor
import com.batterymonitor.hyper.collect.DumpStatus
import com.batterymonitor.hyper.data.Db
import com.batterymonitor.hyper.export.ExportFormat
import com.batterymonitor.hyper.export.ExportResult
import com.batterymonitor.hyper.export.Exporter
import com.batterymonitor.hyper.model.AnomalyRow
import com.batterymonitor.hyper.model.BatteryReading
import com.batterymonitor.hyper.model.ConsumerAgg
import com.batterymonitor.hyper.model.Period
import com.batterymonitor.hyper.model.SnapshotRow
import com.batterymonitor.hyper.service.MonitorService
import com.batterymonitor.hyper.ui.AnomaliesView
import com.batterymonitor.hyper.ui.ConsumersView
import com.batterymonitor.hyper.ui.DashActions
import com.batterymonitor.hyper.ui.DashboardView
import com.batterymonitor.hyper.ui.Palette
import com.batterymonitor.hyper.ui.SettingsView
import com.batterymonitor.hyper.ui.dp
import com.batterymonitor.hyper.ui.pillButton
import com.batterymonitor.hyper.ui.roundedDrawable
import com.batterymonitor.hyper.ui.tv
import com.batterymonitor.hyper.update.UpdateChecker
import com.batterymonitor.hyper.update.UpdateInfo
import com.batterymonitor.hyper.update.UpdatePhase
import com.batterymonitor.hyper.update.UpdateState
import com.batterymonitor.hyper.update.Updater
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity(), DashActions {

    private lateinit var prefs: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val worker = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()

    private var destroyed = false
    private var busy = false
    private var refreshQueued = false
    private var lastExtendedAvailable = false
    private var lastStatus: DumpStatus? = null

    private lateinit var dashboard: DashboardView
    private lateinit var consumersView: ConsumersView
    private lateinit var anomaliesView: AnomaliesView
    private lateinit var settingsView: SettingsView
    private lateinit var contentFrame: FrameLayout
    private lateinit var tabBar: LinearLayout
    private val tabButtons = ArrayList<LinearLayout>()
    private val tabIcons = ArrayList<ImageView>()
    private val tabLabels = ArrayList<TextView>()
    private var currentTab = -1

    // Manual OTA state (nothing here ever runs on a timer or in the background service)
    private var updateState = UpdateState()
    private var updateBusy = false
    private var pendingInstallFile: File? = null
    private var awaitingInstallPermission = false

    private val refreshRunnable = Runnable { refreshNow() }
    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshNow()
            ui.postDelayed(this, 3000L)
        }
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQ_SHIZUKU) {
                ui.post {
                    val granted = grantResult == PackageManager.PERMISSION_GRANTED
                    Toast.makeText(
                        this,
                        if (granted) "Shizuku: доступ получен" else "Shizuku: доступ отклонён",
                        Toast.LENGTH_SHORT
                    ).show()
                    forceRefresh(350)
                    if (granted) triggerCollectNow()
                }
            }
        }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        ui.post { forceRefresh(300) }
    }

    private val shizukuDeadListener = Shizuku.OnBinderDeadListener {
        ui.post { forceRefresh(300) }
    }

    // ------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // Android 15+ enforces edge-to-edge for targetSdk 35: draw behind the bars and pad manually.
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        val root = buildRoot()
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            tabBar.setPadding(dp(6f), dp(6f), dp(6f), dp(8f) + bars.bottom)
            insets
        }
        setContentView(root)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
            Shizuku.addBinderDeadListener(shizukuDeadListener)
        } catch (_: Throwable) {
        }
        selectTab(0)
        refreshNow()
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(pollRunnable)
        ui.postDelayed(pollRunnable, 900L)
        forceRefresh(250)
        maybeContinueAfterInstallPermission()
    }

    override fun onPause() {
        ui.removeCallbacks(pollRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        destroyed = true
        ui.removeCallbacksAndMessages(null)
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
            Shizuku.removeBinderDeadListener(shizukuDeadListener)
        } catch (_: Throwable) {
        }
        io.shutdownNow()
        worker.shutdownNow()
        updateExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        forceRefresh(300)
    }

    // ------------------------------------------------------------ root layout

    private fun buildRoot(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Palette.BG)
        root.addView(buildHeader(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        contentFrame = FrameLayout(this)
        dashboard = DashboardView(this, this)
        consumersView = ConsumersView(this) { forceRefresh(100) }
        anomaliesView = AnomaliesView(this) { confirmClearAnomalies() }
        settingsView = SettingsView(this)
        val fp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        contentFrame.addView(dashboard, fp)
        contentFrame.addView(consumersView, FrameLayout.LayoutParams(fp))
        contentFrame.addView(anomaliesView, FrameLayout.LayoutParams(fp))
        contentFrame.addView(settingsView, FrameLayout.LayoutParams(fp))
        root.addView(contentFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        tabBar = buildTabBar()
        root.addView(tabBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return root
    }

    private fun buildHeader(): View {
        val h = LinearLayout(this)
        h.orientation = LinearLayout.HORIZONTAL
        h.gravity = Gravity.CENTER_VERTICAL
        h.setBackgroundColor(Palette.BG)
        h.setPadding(dp(16f), dp(12f), dp(12f), dp(8f))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(tv("Battery Monitor", 20f, Palette.TEXT, bold = true))
        val sub = tv("HyperOS · локальный мониторинг расхода", 11.5f, Palette.DIM)
        sub.setPadding(0, dp(3f), 0, 0)
        col.addView(sub)
        h.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val exportBtn = pillButton("Экспорт", accent = true, small = true) { showExportDialog() }
        h.addView(exportBtn)
        return h
    }

    private fun buildTabBar(): LinearLayout {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(Palette.BG_BAR)
        bar.setPadding(dp(6f), dp(6f), dp(6f), dp(8f))
        val labels = arrayOf("Дашборд", "Потребители", "Аномалии", "Настройки")
        val icons = intArrayOf(
            R.drawable.ic_tab_dashboard,
            R.drawable.ic_tab_consumers,
            R.drawable.ic_tab_anomalies,
            R.drawable.ic_tab_settings
        )
        for (i in labels.indices) {
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            item.setPadding(0, dp(6f), 0, dp(4f))
            val icon = ImageView(this)
            icon.setImageResource(icons[i])
            item.addView(icon, LinearLayout.LayoutParams(dp(22f), dp(22f)))
            val label = tv(labels[i], 11f, Palette.DIM, medium = true)
            label.setPadding(0, dp(4f), 0, 0)
            item.addView(label)
            item.isClickable = true
            item.setOnClickListener { selectTab(i) }
            bar.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            tabButtons.add(item)
            tabIcons.add(icon)
            tabLabels.add(label)
        }
        return bar
    }

    private fun selectTab(index: Int) {
        if (currentTab == index) return
        currentTab = index
        dashboard.visibility = if (index == 0) View.VISIBLE else View.GONE
        consumersView.visibility = if (index == 1) View.VISIBLE else View.GONE
        anomaliesView.visibility = if (index == 2) View.VISIBLE else View.GONE
        settingsView.visibility = if (index == 3) View.VISIBLE else View.GONE
        for (i in tabButtons.indices) {
            val sel = i == index
            val c = if (sel) Palette.ACCENT else Palette.DIM
            tabIcons[i].setColorFilter(c)
            tabLabels[i].setTextColor(c)
            tabButtons[i].background = if (sel) roundedDrawable(Palette.CHIP_BG, 12f) else null
        }
        forceRefresh(120)
    }

    // ------------------------------------------------------------ refresh pipeline

    private fun forceRefresh(delayMs: Long) {
        if (destroyed) return
        ui.removeCallbacks(refreshRunnable)
        ui.postDelayed(refreshRunnable, delayMs)
    }

    private fun refreshNow() {
        if (destroyed) return
        if (busy) {
            refreshQueued = true
            return
        }
        busy = true
        val appCtx = applicationContext
        val now = System.currentTimeMillis()
        val periodStart = when (consumersView.period) {
            Period.SINCE_CHARGE -> prefs.sessionStartTs
            Period.DAY -> now - 24L * 3600_000L
            Period.HOUR -> now - 3600_000L
            Period.ALL_TIME -> 0L
        }
        io.execute {
            var reading: BatteryReading? = null
            var status: DumpStatus? = null
            var snap: SnapshotRow? = null
            var list: List<ConsumerAgg> = emptyList()
            var anoms: List<AnomalyRow> = emptyList()
            try {
                reading = BatteryReader.read(appCtx)
            } catch (_: Throwable) {
            }
            try {
                status = DumpExecutor.status(appCtx)
            } catch (_: Throwable) {
            }
            val db = try {
                Db.get(appCtx)
            } catch (_: Throwable) {
                null
            }
            if (db != null) {
                try {
                    snap = db.getLatestSnapshot()
                } catch (_: Throwable) {
                }
                try {
                    list = db.getConsumersSince(if (periodStart > 0L) periodStart else 0L)
                } catch (_: Throwable) {
                }
                try {
                    anoms = db.getAnomalies(200)
                } catch (_: Throwable) {
                }
            }
            if (snap == null) snap = try {
                prefs.loadLatest()
            } catch (_: Throwable) {
                null
            }
            ui.post {
                busy = false
                if (destroyed || isFinishing) return@post
                renderAll(reading, snap, status, list, anoms)
                if (refreshQueued) {
                    refreshQueued = false
                    refreshNow()
                }
            }
        }
    }

    private fun renderAll(
        reading: BatteryReading?,
        snap: SnapshotRow?,
        status: DumpStatus?,
        consumers: List<ConsumerAgg>,
        anomalies: List<AnomalyRow>
    ) {
        val cap = listOf(
            reading?.capacityMah ?: 0.0,
            snap?.capacityMah ?: 0.0,
            prefs.lastCapacityMah
        ).firstOrNull { it > 0.0 } ?: 0.0
        dashboard.render(reading, snap, status, prefs.serviceRunning, prefs.lastDumpError, prefs.lastSource)
        consumersView.setData(consumers, cap)
        anomaliesView.setData(anomalies)
        lastStatus = status
        settingsView.render(updateState, status)
        val ext = status?.extendedAvailable == true
        if (ext && !lastExtendedAvailable) {
            lastExtendedAvailable = true
            triggerCollectNow()
        } else if (!ext) {
            lastExtendedAvailable = false
        }
    }

    // ------------------------------------------------------------ DashActions

    override fun onToggleService() {
        if (prefs.serviceRunning) {
            MonitorService.stop(this)
            Toast.makeText(this, "Мониторинг остановлен", Toast.LENGTH_SHORT).show()
            forceRefresh(500)
            return
        }
        val notifOk = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!notifOk) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM_BASE)
        }
        try {
            MonitorService.start(this)
            Toast.makeText(this, "Мониторинг запущен", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "Не удалось запустить службу: ${t.message}", Toast.LENGTH_LONG).show()
        }
        forceRefresh(800)
    }

    override fun onPermissionAction(kind: String) {
        when (kind) {
            "notif" -> {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM_BASE)
                } else {
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                    } catch (_: Throwable) {
                        openAppDetails()
                    }
                }
            }
            "battery" -> openBatteryOptimization()
            "usage" -> {
                try {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (_: Throwable) {
                    Toast.makeText(this, "Не удалось открыть настройки", Toast.LENGTH_SHORT).show()
                }
            }
            "phone" -> {
                if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_PERM_BASE)
                } else {
                    openAppDetails()
                }
            }
            "shizuku" -> onExtendedClick()
            "appinfo" -> openAppDetails()
            "autostart" -> openAutostart()
        }
    }

    private fun openBatteryOptimization() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                openAppDetails()
            }
        }
    }

    private fun openAppDetails() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        } catch (_: Throwable) {
            Toast.makeText(this, "Не удалось открыть настройки приложения", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAutostart() {
        val candidates = arrayOf(
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
        )
        for (i in candidates) {
            try {
                startActivity(i)
                return
            } catch (_: Throwable) {
            }
        }
        Toast.makeText(this, "Откройте «Автозапуск» в настройках приложения вручную", Toast.LENGTH_LONG).show()
        openAppDetails()
    }

    private fun onExtendedClick() {
        val binder = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!binder) {
            showExtendedHelp()
            return
        }
        try {
            if (Shizuku.isPreV11()) {
                showExtendedHelp()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                triggerCollectNow()
                return
            }
            Shizuku.requestPermission(REQ_SHIZUKU)
        } catch (_: Throwable) {
            showExtendedHelp()
        }
    }

    private fun showExtendedHelp() {
        val msg = "Вариант 1 — ADB (без root), выдаётся один раз:\n" +
            "adb shell pm grant $packageName android.permission.DUMP\n" +
            "adb shell appops set $packageName GET_USAGE_STATS allow\n" +
            "adb shell pm grant $packageName android.permission.READ_PHONE_STATE\n\n" +
            "Вариант 2 — Shizuku:\n" +
            "1. Установите Shizuku и запустите его службу через ADB или root.\n" +
            "2. Пока Shizuku запущен, нажмите «Запросить» в строке dumpsys и разрешите доступ.\n\n" +
            "После выдачи прав приложение автоматически снимет dumpsys batterystats и power."
        AlertDialog.Builder(this)
            .setTitle("Расширенные данные dumpsys")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun triggerCollectNow() {
        if (prefs.serviceRunning) {
            MonitorService.requestSnapshot(this)
        } else {
            val appCtx = applicationContext
            try {
                worker.execute {
                    try {
                        Collector.collect(appCtx, manual = true)
                    } catch (_: Throwable) {
                    }
                    ui.post { forceRefresh(150) }
                }
            } catch (_: Throwable) {
            }
        }
        forceRefresh(700)
    }

    // ------------------------------------------------------------ manual OTA updates (Settings tab)

    /** Called from the "Проверить обновление / Скачать и установить / ..." button. */
    fun onUpdatePrimary() {
        if (updateBusy) return
        when (updateState.phase) {
            UpdatePhase.IDLE, UpdatePhase.UP_TO_DATE, UpdatePhase.ERROR -> startUpdateCheck()
            UpdatePhase.AVAILABLE -> updateState.info?.let { startUpdateDownload(it) }
            UpdatePhase.READY_TO_INSTALL -> launchPendingInstaller()
            UpdatePhase.NEED_PERMISSION -> openInstallPermissionSettings(updateState.info)
            UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING -> {}
        }
    }

    /** Called from the "Что нового" button. */
    fun onUpdateNotes() {
        val info = updateState.info ?: return
        val notes = info.notes.ifBlank { "Описание изменений не указано." }
        val builder = AlertDialog.Builder(this)
            .setTitle("Что нового в ${info.versionName}")
            .setMessage(notes)
            .setNegativeButton("Закрыть", null)
        if (updateState.phase == UpdatePhase.AVAILABLE) {
            builder.setPositiveButton("Скачать и установить") { _, _ -> startUpdateDownload(info) }
        } else {
            builder.setPositiveButton("OK", null)
        }
        builder.show()
    }

    private fun setUpdateState(state: UpdateState) {
        updateState = state
        if (!destroyed) settingsView.renderUpdate(state)
    }

    private fun startUpdateCheck() {
        if (updateBusy) return
        updateBusy = true
        setUpdateState(UpdateState(UpdatePhase.CHECKING))
        val appCtx = applicationContext
        try {
            updateExecutor.execute {
                val res = UpdateChecker.check()
                ui.post {
                    updateBusy = false
                    if (destroyed || isFinishing) return@post
                    if (res.ok) {
                        val checkedAt = "Проверено: ${Fmt.full(System.currentTimeMillis())}"
                        if (res.hasUpdate && res.info != null) {
                            setUpdateState(UpdateState(UpdatePhase.AVAILABLE, res.info, message = checkedAt))
                            showUpdateFoundDialog(res.info)
                        } else {
                            setUpdateState(UpdateState(UpdatePhase.UP_TO_DATE, res.info, message = checkedAt))
                            Toast.makeText(this, "Установлена последняя версия", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val err = res.error ?: "Не удалось проверить обновления"
                        setUpdateState(UpdateState(UpdatePhase.ERROR, message = err))
                        Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (t: Throwable) {
            updateBusy = false
            setUpdateState(UpdateState(UpdatePhase.ERROR, message = "Не удалось запустить проверку: ${friendlyError(t)}"))
        }
    }

    private fun showUpdateFoundDialog(info: UpdateInfo) {
        val size = if (info.apkSize > 0L) " (${Fmt.bytes(info.apkSize)})" else ""
        val notes = info.notes.ifBlank { "Новая версия опубликована на GitHub Releases." }
        AlertDialog.Builder(this)
            .setTitle("Доступно обновление ${info.versionName}$size")
            .setMessage("Установлена версия ${BuildConfig.VERSION_NAME}.\n\n$notes")
            .setPositiveButton("Скачать и установить") { _, _ -> startUpdateDownload(info) }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun startUpdateDownload(info: UpdateInfo) {
        if (updateBusy) return
        updateBusy = true
        val knownTotal = info.apkSize
        setUpdateState(UpdateState(UpdatePhase.DOWNLOADING, info, 0, 0L, knownTotal, ""))
        val appCtx = applicationContext
        try {
            updateExecutor.execute {
                try {
                    val file = Updater.downloadAndVerify(appCtx, info) { done, total ->
                        ui.post {
                            if (destroyed) return@post
                            if (updateState.phase != UpdatePhase.DOWNLOADING) return@post
                            val totalBytes = if (total > 0L) total else knownTotal
                            val pct = if (totalBytes > 0L) ((done * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            setUpdateState(
                                updateState.copy(
                                    progressPct = pct,
                                    downloadedBytes = done,
                                    totalBytes = totalBytes
                                )
                            )
                        }
                    }
                    ui.post {
                        updateBusy = false
                        if (destroyed || isFinishing) return@post
                        pendingInstallFile = file
                        setUpdateState(
                            UpdateState(
                                UpdatePhase.READY_TO_INSTALL,
                                info,
                                100,
                                file.length(),
                                file.length(),
                                "Загружено и проверено. Запускаю установщик…"
                            )
                        )
                        launchPendingInstaller()
                    }
                } catch (t: Throwable) {
                    ui.post {
                        updateBusy = false
                        if (destroyed || isFinishing) return@post
                        setUpdateState(
                            UpdateState(
                                UpdatePhase.ERROR,
                                info,
                                message = "Ошибка загрузки: ${friendlyError(t)}"
                            )
                        )
                        Toast.makeText(this, "Ошибка загрузки: ${friendlyError(t)}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (t: Throwable) {
            updateBusy = false
            setUpdateState(UpdateState(UpdatePhase.ERROR, info, message = "Не удалось запустить загрузку: ${friendlyError(t)}"))
        }
    }

    private fun friendlyError(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private fun launchPendingInstaller() {
        val file = pendingInstallFile
        if (file == null || !file.isFile) {
            setUpdateState(
                UpdateState(
                    UpdatePhase.ERROR,
                    updateState.info,
                    message = "Файл обновления не найден — скачайте заново"
                )
            )
            return
        }
        if (!Updater.canInstallPackages(this)) {
            openInstallPermissionSettings(updateState.info)
            return
        }
        awaitingInstallPermission = false
        if (Updater.launchInstaller(this, file)) {
            setUpdateState(
                updateState.copy(
                    phase = UpdatePhase.READY_TO_INSTALL,
                    message = "Установщик открыт. Подтвердите установку, а если отменили — нажмите кнопку ещё раз."
                )
            )
        } else {
            setUpdateState(
                UpdateState(
                    UpdatePhase.ERROR,
                    updateState.info,
                    message = "Не удалось открыть системный установщик"
                )
            )
        }
    }

    private fun openInstallPermissionSettings(info: UpdateInfo?) {
        setUpdateState(
            UpdateState(
                UpdatePhase.NEED_PERMISSION,
                info,
                message = "Разрешите установку неизвестных приложений для Battery Monitor и вернитесь в приложение — установка продолжится автоматически."
            )
        )
        val opened = try {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            true
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                true
            } catch (_: Throwable) {
                false
            }
        }
        if (opened) {
            awaitingInstallPermission = true
        } else {
            awaitingInstallPermission = false
            setUpdateState(
                UpdateState(
                    UpdatePhase.ERROR,
                    info,
                    message = "Не удалось открыть настройки. Разрешите установку неизвестных приложений в настройках Android вручную."
                )
            )
        }
    }

    private fun maybeContinueAfterInstallPermission() {
        if (!awaitingInstallPermission) return
        if (Updater.canInstallPackages(this)) {
            awaitingInstallPermission = false
            launchPendingInstaller()
        }
    }

    // ------------------------------------------------------------ export & anomalies

    private fun showExportDialog() {
        val options = arrayOf(
            "CSV — таблицы для Excel (снимки, потребители, аномалии)",
            "TXT — текстовый отчёт о сессии"
        )
        AlertDialog.Builder(this)
            .setTitle("Экспорт сессии")
            .setItems(options) { _, which ->
                doExport(if (which == 0) ExportFormat.CSV else ExportFormat.TXT)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun doExport(fmt: ExportFormat) {
        Toast.makeText(this, "Экспорт…", Toast.LENGTH_SHORT).show()
        val appCtx = applicationContext
        try {
            worker.execute {
                val res: ExportResult? = try {
                    Exporter.build(appCtx, fmt)
                } catch (_: Throwable) {
                    null
                }
                ui.post {
                    if (destroyed || isFinishing) return@post
                    showExportResult(res)
                }
            }
        } catch (_: Throwable) {
            Toast.makeText(this, "Не удалось запустить экспорт", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showExportResult(res: ExportResult?) {
        if (res == null || !res.ok) {
            AlertDialog.Builder(this)
                .setTitle("Ошибка экспорта")
                .setMessage(res?.error ?: "Не удалось сохранить файл")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val path = res.publicPath ?: res.fallbackFilePath ?: res.fileName
        val lines = res.content.count { it == '\n' }
        val msg = "Файл сохранён:\n$path\n\nСтрок: $lines\nФормат: ${res.format.label}"
        AlertDialog.Builder(this)
            .setTitle("Экспорт готов")
            .setMessage(msg)
            .setPositiveButton("Поделиться") { _, _ ->
                try {
                    startActivity(Exporter.shareIntent(res))
                } catch (_: Throwable) {
                    Toast.makeText(this, "Нет приложения для отправки", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun confirmClearAnomalies() {
        AlertDialog.Builder(this)
            .setTitle("Очистить лог аномалий?")
            .setMessage("Все записи вкладки «Аномалии» будут удалены.")
            .setPositiveButton("Очистить") { _, _ ->
                val appCtx = applicationContext
                try {
                    worker.execute {
                        try {
                            Db.get(appCtx).deleteAnomalies()
                        } catch (_: Throwable) {
                        }
                        ui.post { forceRefresh(150) }
                    }
                } catch (_: Throwable) {
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    companion object {
        private const val REQ_PERM_BASE = 100
        private const val REQ_SHIZUKU = 200
    }
}
