package com.batterymonitor.hyper.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.MainActivity
import com.batterymonitor.hyper.Prefs
import com.batterymonitor.hyper.R
import com.batterymonitor.hyper.collect.BatteryReader
import com.batterymonitor.hyper.collect.Collector
import com.batterymonitor.hyper.model.BatteryReading
import com.batterymonitor.hyper.model.SnapshotRow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight always-on foreground service:
 *  - silent low-importance notification (mA, W, temperature, top consumer), refreshed
 *    every 60 s while the screen is on and every 5 min while it is off;
 *  - SQLite snapshot + privileged dumpsys every 10 minutes and on power plug events;
 *  - screen on/off tracking for the SoT fallback (no wake locks held).
 */
class MonitorService : Service() {

    private lateinit var prefs: Prefs
    private lateinit var notifManager: NotificationManager
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val collectBusy = AtomicBoolean(false)
    private val notifBusy = AtomicBoolean(false)
    private var receiversRegistered = false
    private var loopsStarted = false

    private val notifTick = object : Runnable {
        override fun run() {
            refreshNotification()
            val screenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true
            handler.postDelayed(this, if (screenOn) NOTIF_SCREEN_ON_MS else NOTIF_SCREEN_OFF_MS)
        }
    }

    private val snapshotTick = object : Runnable {
        override fun run() {
            enqueueCollect()
            handler.postDelayed(this, SNAPSHOT_INTERVAL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val now = System.currentTimeMillis()
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> prefs.onScreenOn(now)
                Intent.ACTION_SCREEN_OFF -> prefs.onScreenOff(now)
                else -> return
            }
            handler.removeCallbacks(notifTick)
            handler.post(notifTick)
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    // Capture the charge/discharge boundary immediately.
                    handler.removeCallbacks(snapshotTick)
                    handler.postDelayed({ enqueueCollect() }, 1500L)
                    handler.postDelayed(snapshotTick, SNAPSHOT_INTERVAL_MS)
                    handler.removeCallbacks(notifTick)
                    handler.post(notifTick)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        notifManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
        registerReceivers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            prefs.monitoringEnabled = false
            prefs.serviceRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val snap = prefs.loadLatest()
        val initial = buildNotification(null, snap)
        startForeground(NOTIF_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        prefs.serviceRunning = true
        if (!loopsStarted) {
            loopsStarted = true
            handler.post(notifTick)
            handler.post(snapshotTick)
        } else if (action == ACTION_REFRESH) {
            handler.removeCallbacks(snapshotTick)
            handler.post(snapshotTick)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        prefs.serviceRunning = false
        handler.removeCallbacksAndMessages(null)
        if (receiversRegistered) {
            try {
                unregisterReceiver(screenReceiver)
                unregisterReceiver(powerReceiver)
            } catch (_: Throwable) {
            }
            receiversRegistered = false
        }
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ------------------------------------------------------------ internals

    private fun registerReceivers() {
        if (receiversRegistered) return
        try {
            registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                },
                Context.RECEIVER_NOT_EXPORTED
            )
            registerReceiver(
                powerReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_POWER_CONNECTED)
                    addAction(Intent.ACTION_POWER_DISCONNECTED)
                },
                Context.RECEIVER_NOT_EXPORTED
            )
            receiversRegistered = true
        } catch (_: Throwable) {
            receiversRegistered = false
        }
    }

    private fun ensureChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "Мониторинг батареи", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Тихое уведомление: ток, мощность, температура и главный потребитель"
        ch.setShowBadge(false)
        ch.enableLights(false)
        ch.enableVibration(false)
        ch.setSound(null, null)
        ch.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        notifManager.createNotificationChannel(ch)
    }

    private fun enqueueCollect() {
        if (!collectBusy.compareAndSet(false, true)) return
        try {
            worker.execute {
                try {
                    val res = Collector.collect(applicationContext, manual = true)
                    handler.post {
                        notifManager.notify(NOTIF_ID, buildNotification(null, res.snapshot))
                    }
                } catch (_: Throwable) {
                } finally {
                    collectBusy.set(false)
                }
            }
        } catch (_: Throwable) {
            collectBusy.set(false)
        }
    }

    private fun refreshNotification() {
        if (!notifBusy.compareAndSet(false, true)) return
        try {
            worker.execute {
                try {
                    val reading = BatteryReader.read(applicationContext)
                    val snap = prefs.loadLatest()
                    val n = buildNotification(reading, snap)
                    handler.post { notifManager.notify(NOTIF_ID, n) }
                } catch (_: Throwable) {
                } finally {
                    notifBusy.set(false)
                }
            }
        } catch (_: Throwable) {
            notifBusy.set(false)
        }
    }

    private fun buildNotification(reading: BatteryReading?, snap: SnapshotRow?): Notification {
        val level = reading?.level ?: snap?.level ?: 0
        val current = when {
            reading != null -> if (reading.currentKnown) reading.currentMa else 0.0
            else -> snap?.currentMa ?: 0.0
        }
        val temp = reading?.tempC?.takeIf { it > 0.0 } ?: snap?.tempC ?: 0.0
        val power = reading?.powerW?.takeIf { it > 0.0 } ?: snap?.powerW ?: 0.0
        val charging = reading?.charging ?: snap?.charging ?: false
        val top = snap?.topConsumer?.takeIf { it.isNotBlank() && it != "—" } ?: "—"
        val rate = snap?.dischargeRatePctH ?: 0.0
        val source = snap?.source ?: "base"

        val head = ArrayList<String>()
        head.add((if (charging) "⚡ " else "") + "$level%")
        head.add(if (current > 0.0) "${current.roundToInt()} мА" else "ток н/д")
        if (power > 0.0) head.add(Fmt.n2(power) + " Вт")
        if (temp > 0.0) head.add(Fmt.n1(temp) + "°C")
        val title = "Батарея " + head.joinToString(" · ")

        val tail = ArrayList<String>()
        tail.add("Потребитель: $top")
        if (abs(rate) >= 0.05) {
            tail.add((if (rate < 0.0) "▲ " + Fmt.n1(-rate) else "▼ " + Fmt.n1(rate)) + "%/ч")
        }
        tail.add(if (source == "base") "базовый уровень" else "источник: $source")
        val text = tail.joinToString(" · ")

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_battery)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText("$title\n$text"))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setDefaults(0)
            .setSound(null)
            .setVibrate(null)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val ACTION_START = "com.batterymonitor.hyper.action.START"
        const val ACTION_STOP = "com.batterymonitor.hyper.action.STOP"
        const val ACTION_REFRESH = "com.batterymonitor.hyper.action.REFRESH"

        private const val CHANNEL_ID = "monitor"
        private const val NOTIF_ID = 1001
        private const val SNAPSHOT_INTERVAL_MS = 10 * 60_000L
        private const val NOTIF_SCREEN_ON_MS = 60_000L
        private const val NOTIF_SCREEN_OFF_MS = 5 * 60_000L

        fun start(ctx: Context) {
            val app = ctx.applicationContext
            Prefs(app).monitoringEnabled = true
            val i = Intent(app, MonitorService::class.java).setAction(ACTION_START)
            app.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            val app = ctx.applicationContext
            Prefs(app).monitoringEnabled = false
            app.stopService(Intent(app, MonitorService::class.java).setAction(ACTION_STOP))
            Prefs(app).serviceRunning = false
        }

        /** Asks a running service for an immediate snapshot. */
        fun requestSnapshot(ctx: Context) {
            val app = ctx.applicationContext
            if (!Prefs(app).serviceRunning) return
            try {
                app.startService(Intent(app, MonitorService::class.java).setAction(ACTION_REFRESH))
            } catch (_: Throwable) {
            }
        }
    }
}
