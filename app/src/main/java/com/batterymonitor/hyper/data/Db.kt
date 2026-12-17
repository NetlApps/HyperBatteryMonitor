package com.batterymonitor.hyper.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.batterymonitor.hyper.model.AnomalyRow
import com.batterymonitor.hyper.model.ConsumerAgg
import com.batterymonitor.hyper.model.ConsumerDelta
import com.batterymonitor.hyper.model.SnapshotRow

/**
 * Tiny SQLite layer (no Room / no KSP) - keeps the APK small and the build fast.
 */
class Db private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                level INTEGER,
                temp_c REAL,
                voltage_v REAL,
                current_ma REAL,
                power_w REAL,
                capacity_mah REAL,
                charge_counter_mah REAL,
                charging INTEGER,
                charge_source TEXT,
                screen_on INTEGER,
                network_type TEXT,
                network_signal TEXT,
                network_operator TEXT,
                signal_level INTEGER,
                sot_ms INTEGER,
                deep_sleep_pct REAL,
                discharge_rate_pct_h REAL,
                top_consumer TEXT,
                top_consumer_mah REAL,
                top_wakelock TEXT,
                stats_start_ts INTEGER,
                source TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_snapshots_ts ON snapshots(ts)")
        db.execSQL(
            """
            CREATE TABLE consumers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                snapshot_id INTEGER,
                ts INTEGER NOT NULL,
                key TEXT NOT NULL,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                uid INTEGER,
                mah REAL DEFAULT 0,
                bg_ms INTEGER DEFAULT 0,
                breakdown TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_consumers_ts ON consumers(ts)")
        db.execSQL("CREATE INDEX idx_consumers_key_ts ON consumers(key, ts)")
        db.execSQL(
            """
            CREATE TABLE anomalies (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                kind TEXT NOT NULL,
                severity INTEGER NOT NULL,
                title TEXT NOT NULL,
                detail TEXT NOT NULL,
                current_ma REAL,
                temp_c REAL,
                level INTEGER,
                network TEXT,
                top_consumer TEXT,
                top_wakelock TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_anomalies_ts ON anomalies(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 only; future migrations go here.
    }

    fun insertSnapshot(s: SnapshotRow): Long {
        val cv = ContentValues().apply {
            put("ts", s.ts)
            put("level", s.level)
            put("temp_c", s.tempC)
            put("voltage_v", s.voltageV)
            put("current_ma", s.currentMa)
            put("power_w", s.powerW)
            put("capacity_mah", s.capacityMah)
            put("charge_counter_mah", s.chargeCounterMah)
            put("charging", if (s.charging) 1 else 0)
            put("charge_source", s.chargeSource)
            put("screen_on", if (s.screenOn) 1 else 0)
            put("network_type", s.networkType)
            put("network_signal", s.networkSignal)
            put("network_operator", s.networkOperator)
            put("signal_level", s.signalLevel)
            put("sot_ms", s.sotMs)
            put("deep_sleep_pct", s.deepSleepPct)
            put("discharge_rate_pct_h", s.dischargeRatePctH)
            put("top_consumer", s.topConsumer)
            put("top_consumer_mah", s.topConsumerMah)
            put("top_wakelock", s.topWakelock)
            put("stats_start_ts", s.statsStartTs)
            put("source", s.source)
        }
        return writableDatabase.insert("snapshots", null, cv)
    }

    fun insertConsumers(snapshotId: Long, ts: Long, items: List<ConsumerDelta>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (c in items) {
                val cv = ContentValues().apply {
                    put("snapshot_id", snapshotId)
                    put("ts", ts)
                    put("key", c.key)
                    put("name", c.name)
                    put("category", c.category)
                    put("uid", c.uid)
                    put("mah", c.mah)
                    put("bg_ms", c.bgMs)
                    put("breakdown", c.breakdown)
                }
                db.insert("consumers", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun insertAnomaly(a: AnomalyRow): Long {
        val cv = ContentValues().apply {
            put("ts", a.ts)
            put("kind", a.kind)
            put("severity", a.severity)
            put("title", a.title)
            put("detail", a.detail)
            put("current_ma", a.currentMa)
            put("temp_c", a.tempC)
            put("level", a.level)
            put("network", a.network)
            put("top_consumer", a.topConsumer)
            put("top_wakelock", a.topWakelock)
        }
        return writableDatabase.insert("anomalies", null, cv)
    }

    fun getLatestSnapshot(): SnapshotRow? {
        readableDatabase.query(
            "snapshots", null, null, null, null, null, "ts DESC", "1"
        ).use { c ->
            if (c.moveToFirst()) return c.toSnapshot()
        }
        return null
    }

    fun getSnapshotsSince(sinceTs: Long, limit: Int = 5000): List<SnapshotRow> {
        val out = ArrayList<SnapshotRow>()
        readableDatabase.query(
            "snapshots", null, "ts >= ?", arrayOf(sinceTs.toString()),
            null, null, "ts ASC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) out.add(c.toSnapshot())
        }
        return out
    }

    fun getFirstSnapshotSince(sinceTs: Long): SnapshotRow? {
        readableDatabase.query(
            "snapshots", null, "ts >= ?", arrayOf(sinceTs.toString()),
            null, null, "ts ASC", "1"
        ).use { c ->
            if (c.moveToFirst()) return c.toSnapshot()
        }
        return null
    }

    fun getPreviousSnapshot(beforeTs: Long): SnapshotRow? {
        readableDatabase.query(
            "snapshots", null, "ts < ?", arrayOf(beforeTs.toString()),
            null, null, "ts DESC", "1"
        ).use { c ->
            if (c.moveToFirst()) return c.toSnapshot()
        }
        return null
    }

    fun countSnapshots(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM snapshots", null).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    /** Aggregated consumption per key for ts >= sinceTs. */
    fun getConsumersSince(sinceTs: Long): List<ConsumerAgg> {
        val out = ArrayList<ConsumerAgg>()
        val sql =
            "SELECT key, MAX(name) AS name, MAX(category) AS category, MAX(uid) AS uid, " +
                "SUM(mah) AS mah, SUM(bg_ms) AS bg_ms, COALESCE(MAX(breakdown), '') AS breakdown " +
                "FROM consumers WHERE ts >= ? GROUP BY key"
        readableDatabase.rawQuery(sql, arrayOf(sinceTs.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ConsumerAgg(
                        key = c.getString(0),
                        name = c.getString(1) ?: c.getString(0),
                        category = c.getString(2) ?: "app",
                        uid = c.getInt(3),
                        mah = c.getDouble(4),
                        bgMs = c.getLong(5),
                        breakdown = c.getString(6) ?: ""
                    )
                )
            }
        }
        return out
    }

    fun getAnomalies(limit: Int = 500): List<AnomalyRow> {
        val out = ArrayList<AnomalyRow>()
        readableDatabase.query(
            "anomalies", null, null, null, null, null, "ts DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    AnomalyRow(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                        kind = c.getString(c.getColumnIndexOrThrow("kind")),
                        severity = c.getInt(c.getColumnIndexOrThrow("severity")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        detail = c.getString(c.getColumnIndexOrThrow("detail")),
                        currentMa = c.getDouble(c.getColumnIndexOrThrow("current_ma")),
                        tempC = c.getDouble(c.getColumnIndexOrThrow("temp_c")),
                        level = c.getInt(c.getColumnIndexOrThrow("level")),
                        network = c.getString(c.getColumnIndexOrThrow("network")) ?: "",
                        topConsumer = c.getString(c.getColumnIndexOrThrow("top_consumer")) ?: "",
                        topWakelock = c.getString(c.getColumnIndexOrThrow("top_wakelock")) ?: ""
                    )
                )
            }
        }
        return out
    }

    fun deleteAnomalies() {
        writableDatabase.delete("anomalies", null, null)
    }

    fun prune(snapshotCutoff: Long, consumerCutoff: Long, anomalyCutoff: Long) {
        val db = writableDatabase
        db.delete("snapshots", "ts < ?", arrayOf(snapshotCutoff.toString()))
        db.delete("consumers", "ts < ?", arrayOf(consumerCutoff.toString()))
        db.delete("anomalies", "ts < ?", arrayOf(anomalyCutoff.toString()))
    }

    private fun Cursor.toSnapshot(): SnapshotRow = SnapshotRow(
        id = getLong(getColumnIndexOrThrow("id")),
        ts = getLong(getColumnIndexOrThrow("ts")),
        level = getInt(getColumnIndexOrThrow("level")),
        tempC = getDouble(getColumnIndexOrThrow("temp_c")),
        voltageV = getDouble(getColumnIndexOrThrow("voltage_v")),
        currentMa = getDouble(getColumnIndexOrThrow("current_ma")),
        powerW = getDouble(getColumnIndexOrThrow("power_w")),
        capacityMah = getDouble(getColumnIndexOrThrow("capacity_mah")),
        chargeCounterMah = getDouble(getColumnIndexOrThrow("charge_counter_mah")),
        charging = getInt(getColumnIndexOrThrow("charging")) != 0,
        chargeSource = getString(getColumnIndexOrThrow("charge_source")) ?: "—",
        screenOn = getInt(getColumnIndexOrThrow("screen_on")) != 0,
        networkType = getString(getColumnIndexOrThrow("network_type")) ?: "—",
        networkSignal = getString(getColumnIndexOrThrow("network_signal")) ?: "",
        networkOperator = getString(getColumnIndexOrThrow("network_operator")) ?: "",
        signalLevel = getInt(getColumnIndexOrThrow("signal_level")),
        sotMs = getLong(getColumnIndexOrThrow("sot_ms")),
        deepSleepPct = getDouble(getColumnIndexOrThrow("deep_sleep_pct")),
        dischargeRatePctH = getDouble(getColumnIndexOrThrow("discharge_rate_pct_h")),
        topConsumer = getString(getColumnIndexOrThrow("top_consumer")) ?: "—",
        topConsumerMah = getDouble(getColumnIndexOrThrow("top_consumer_mah")),
        topWakelock = getString(getColumnIndexOrThrow("top_wakelock")) ?: "—",
        statsStartTs = getLong(getColumnIndexOrThrow("stats_start_ts")),
        source = getString(getColumnIndexOrThrow("source")) ?: "base"
    )

    companion object {
        private const val NAME = "battery_monitor.db"
        private const val VERSION = 1

        @Volatile
        private var instance: Db? = null

        fun get(context: Context): Db {
            val existing = instance
            if (existing != null) return existing
            synchronized(this) {
                val again = instance
                if (again != null) return again
                val created = Db(context)
                instance = created
                return created
            }
        }
    }
}
