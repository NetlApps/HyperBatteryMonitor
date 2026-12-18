package com.batterymonitor.hyper

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.batterymonitor.hyper.model.SnapshotRow
import org.json.JSONObject

/**
 * Lightweight SharedPreferences wrapper: session timing, cumulative-delta baseline,
 * cached latest snapshot and misc flags. No heavy serialization libraries.
 */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("hbm_prefs", Context.MODE_PRIVATE)

    var monitoringEnabled: Boolean
        get() = sp.getBoolean("monitoring_enabled", false)
        set(v) = sp.edit().putBoolean("monitoring_enabled", v).apply()

    var serviceRunning: Boolean
        get() = sp.getBoolean("service_running", false)
        set(v) = sp.edit().putBoolean("service_running", v).apply()

    var sessionStartTs: Long
        get() = sp.getLong("session_start_ts", 0L)
        set(v) = sp.edit().putLong("session_start_ts", v).apply()

    var sessionStartElapsed: Long
        get() = sp.getLong("session_start_elapsed", 0L)
        set(v) = sp.edit().putLong("session_start_elapsed", v).apply()

    var sessionStartLevel: Int
        get() = sp.getInt("session_start_level", -1)
        set(v) = sp.edit().putInt("session_start_level", v).apply()

    var screenOnAtStart: Boolean
        get() = sp.getBoolean("screen_on_at_start", false)
        set(v) = sp.edit().putBoolean("screen_on_at_start", v).apply()

    var trackedScreenMs: Long
        get() = sp.getLong("tracked_screen_ms", 0L)
        set(v) = sp.edit().putLong("tracked_screen_ms", v).apply()

    /** Wall-clock timestamp when screen became interactive, 0 when screen is off. */
    var screenOnSinceWall: Long
        get() = sp.getLong("screen_on_since_wall", 0L)
        set(v) = sp.edit().putLong("screen_on_since_wall", v).apply()

    /** Cumulative deep-sleep ms (elapsedRealtime - uptimeMillis) sampled when session started. */
    var deepSleepBaseMs: Long
        get() = sp.getLong("deep_sleep_base_ms", 0L)
        set(v) = sp.edit().putLong("deep_sleep_base_ms", v).apply()

    var lastCapacityMah: Double
        get() = sp.getFloat("last_capacity_mah", 0f).toDouble()
        set(v) = sp.edit().putFloat("last_capacity_mah", v.toFloat()).apply()

    var wasCharging: Boolean
        get() = sp.getBoolean("was_charging", false)
        set(v) = sp.edit().putBoolean("was_charging", v).apply()

    var lastSource: String
        get() = sp.getString("last_source", "—") ?: "—"
        set(v) = sp.edit().putString("last_source", v).apply()

    var lastDumpTs: Long
        get() = sp.getLong("last_dump_ts", 0L)
        set(v) = sp.edit().putLong("last_dump_ts", v).apply()

    var lastDumpError: String
        get() = sp.getString("last_dump_error", "") ?: ""
        set(v) = sp.edit().putString("last_dump_error", v).apply()

    var lastSnapshotTs: Long
        get() = sp.getLong("last_snapshot_ts", 0L)
        set(v) = sp.edit().putLong("last_snapshot_ts", v).apply()

    var lastPruneTs: Long
        get() = sp.getLong("last_prune_ts", 0L)
        set(v) = sp.edit().putLong("last_prune_ts", v).apply()

    /** JSON object: {"key": [cumMah, cumDurMs]} - cumulative counters from the last successful dump. */
    var cumStateJson: String
        get() = sp.getString("cum_state_json", "") ?: ""
        set(v) = sp.edit().putString("cum_state_json", v).apply()

    var cumStatsStartTs: Long
        get() = sp.getLong("cum_stats_start_ts", 0L)
        set(v) = sp.edit().putLong("cum_stats_start_ts", v).apply()

    var cumTs: Long
        get() = sp.getLong("cum_ts", 0L)
        set(v) = sp.edit().putLong("cum_ts", v).apply()

    fun lastAnomalyTs(kind: String): Long = sp.getLong("anomaly_ts_$kind", 0L)

    fun setLastAnomalyTs(kind: String, ts: Long) {
        sp.edit().putLong("anomaly_ts_$kind", ts).apply()
    }

    /** Starts a new discharge session (unplug / first launch). */
    fun resetSession(now: Long, level: Int, screenOn: Boolean) {
        val elapsed = SystemClock.elapsedRealtime()
        sp.edit()
            .putLong("session_start_ts", now)
            .putLong("session_start_elapsed", elapsed)
            .putInt("session_start_level", level)
            .putBoolean("screen_on_at_start", screenOn)
            .putLong("tracked_screen_ms", 0L)
            .putLong("screen_on_since_wall", if (screenOn) now else 0L)
            .putLong("deep_sleep_base_ms", elapsed - SystemClock.uptimeMillis())
            .apply()
    }

    fun ensureSession(now: Long, level: Int, screenOn: Boolean) {
        if (sessionStartTs == 0L) {
            resetSession(now, level, screenOn)
        } else if (sessionStartLevel < 0 && level >= 0) {
            sessionStartLevel = level
        }
    }

    /** Detects charger unplug and starts a fresh "since last charge" session. */
    fun updateChargingSession(charging: Boolean, now: Long, level: Int, screenOn: Boolean) {
        ensureSession(now, level, screenOn)
        val prev = wasCharging
        if (prev != charging) {
            wasCharging = charging
            if (prev && !charging) resetSession(now, level, screenOn)
        }
    }

    fun onScreenOn(now: Long) {
        if (screenOnSinceWall == 0L) screenOnSinceWall = now
    }

    fun onScreenOff(now: Long) {
        val since = screenOnSinceWall
        if (since > 0L) {
            val add = (now - since).coerceAtLeast(0L)
            sp.edit()
                .putLong("tracked_screen_ms", trackedScreenMs + add)
                .putLong("screen_on_since_wall", 0L)
                .apply()
        }
    }

    fun trackedScreenMs(now: Long): Long {
        val base = trackedScreenMs
        val since = screenOnSinceWall
        return if (since > 0L) base + (now - since).coerceAtLeast(0L) else base
    }

    /** Reconciles screen tracker after process restart / reboot. */
    fun reconcileScreen(screenOn: Boolean, now: Long) {
        val elapsed = SystemClock.elapsedRealtime()
        val rebooted = sessionStartTs != 0L && sessionStartElapsed > elapsed
        if (rebooted) {
            // Device rebooted: the old session/screen counters belong to a previous boot.
            // Reset them consistently so SoT / deep sleep / "since charge" do not drift.
            sp.edit()
                .putLong("session_start_ts", now)
                .putLong("session_start_elapsed", elapsed)
                .putInt("session_start_level", -1)
                .putBoolean("screen_on_at_start", screenOn)
                .putLong("tracked_screen_ms", 0L)
                .putLong("screen_on_since_wall", if (screenOn) now else 0L)
                .putLong("deep_sleep_base_ms", elapsed - SystemClock.uptimeMillis())
                .putString("cum_state_json", "")
                .putLong("cum_stats_start_ts", 0L)
                .putLong("cum_ts", 0L)
                .apply()
            return
        }
        val since = screenOnSinceWall
        if (screenOn && since == 0L) {
            screenOnSinceWall = now
        } else if (!screenOn && since != 0L) {
            onScreenOff(now)
        }
    }

    fun saveLatest(s: SnapshotRow) {
        val o = JSONObject()
        o.put("id", s.id)
        o.put("ts", s.ts)
        o.put("level", s.level)
        o.put("tempC", s.tempC)
        o.put("voltageV", s.voltageV)
        o.put("currentMa", s.currentMa)
        o.put("powerW", s.powerW)
        o.put("capacityMah", s.capacityMah)
        o.put("chargeCounterMah", s.chargeCounterMah)
        o.put("charging", s.charging)
        o.put("chargeSource", s.chargeSource)
        o.put("screenOn", s.screenOn)
        o.put("networkType", s.networkType)
        o.put("networkSignal", s.networkSignal)
        o.put("networkOperator", s.networkOperator)
        o.put("signalLevel", s.signalLevel)
        o.put("sotMs", s.sotMs)
        o.put("deepSleepPct", s.deepSleepPct)
        o.put("dischargeRatePctH", s.dischargeRatePctH)
        o.put("topConsumer", s.topConsumer)
        o.put("topConsumerMah", s.topConsumerMah)
        o.put("topWakelock", s.topWakelock)
        o.put("statsStartTs", s.statsStartTs)
        o.put("source", s.source)
        sp.edit().putString("latest_snapshot_json", o.toString()).putLong("last_snapshot_ts", s.ts).apply()
    }

    fun loadLatest(): SnapshotRow? {
        val raw = sp.getString("latest_snapshot_json", "") ?: ""
        if (raw.isEmpty()) return null
        return try {
            val o = JSONObject(raw)
            SnapshotRow(
                id = o.optLong("id", 0L),
                ts = o.optLong("ts", 0L),
                level = o.optInt("level", 0),
                tempC = o.optDouble("tempC", 0.0),
                voltageV = o.optDouble("voltageV", 0.0),
                currentMa = o.optDouble("currentMa", 0.0),
                powerW = o.optDouble("powerW", 0.0),
                capacityMah = o.optDouble("capacityMah", 0.0),
                chargeCounterMah = o.optDouble("chargeCounterMah", 0.0),
                charging = o.optBoolean("charging", false),
                chargeSource = o.optString("chargeSource", "—"),
                screenOn = o.optBoolean("screenOn", false),
                networkType = o.optString("networkType", "—"),
                networkSignal = o.optString("networkSignal", ""),
                networkOperator = o.optString("networkOperator", ""),
                signalLevel = o.optInt("signalLevel", -1),
                sotMs = o.optLong("sotMs", 0L),
                deepSleepPct = o.optDouble("deepSleepPct", 0.0),
                dischargeRatePctH = o.optDouble("dischargeRatePctH", 0.0),
                topConsumer = o.optString("topConsumer", "—"),
                topConsumerMah = o.optDouble("topConsumerMah", 0.0),
                topWakelock = o.optString("topWakelock", "—"),
                statsStartTs = o.optLong("statsStartTs", 0L),
                source = o.optString("source", "base")
            )
        } catch (t: Throwable) {
            null
        }
    }
}
