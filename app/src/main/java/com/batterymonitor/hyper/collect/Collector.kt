package com.batterymonitor.hyper.collect

import android.content.Context
import android.os.SystemClock
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.Prefs
import com.batterymonitor.hyper.data.Db
import com.batterymonitor.hyper.model.AnomalyRow
import com.batterymonitor.hyper.model.BatteryStatsDump
import com.batterymonitor.hyper.model.Cat
import com.batterymonitor.hyper.model.ConsumerDelta
import com.batterymonitor.hyper.model.CumItem
import com.batterymonitor.hyper.model.PowerInfo
import com.batterymonitor.hyper.model.SnapshotRow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One collection pass: base telemetry, session/screen tracking, optional privileged
 * dumpsys (DUMP permission or Shizuku), cumulative -> delta conversion, anomaly detection
 * and persistence into SQLite + SharedPreferences.
 */
object Collector {

    private const val IDLE_CURRENT_MA = 600.0
    private const val IDLE_JUMP_MA = 350.0
    private const val IDLE_TEMP_C = 38.5
    private const val IDLE_TEMP_RISE_C = 1.5
    private const val ANOMALY_DEDUP_MS = 18 * 60_000L
    private const val PRUNE_INTERVAL_MS = 60 * 60_000L
    private const val KEEP_SNAPSHOTS_MS = 14L * 24 * 3600_000L
    private const val KEEP_ANOMALIES_MS = 30L * 24 * 3600_000L

    private val lock = Any()

    data class CollectResult(val snapshot: SnapshotRow, val anomalies: Int, val deltas: Int)

    fun collect(ctx: Context, manual: Boolean = false): CollectResult = synchronized(lock) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val db = Db.get(app)
        val r = BatteryReader.read(app)
        val now = r.ts

        // ---- session & screen tracking ----
        prefs.ensureSession(now, r.level, r.screenOn)
        prefs.updateChargingSession(r.charging, now, r.level, r.screenOn)
        if (r.charging && r.level >= 100 && prefs.sessionStartLevel < 100) {
            prefs.resetSession(now, 100, r.screenOn)
        }
        prefs.reconcileScreen(r.screenOn, now)

        // ---- extended layer: dumpsys via DUMP or Shizuku ----
        var dump: BatteryStatsDump? = null
        var power: PowerInfo? = null
        var source = "base"
        val status = try {
            DumpExecutor.status(app)
        } catch (t: Throwable) {
            DumpStatus(false, false, false, false)
        }
        if (status.extendedAvailable) {
            try {
                val res = DumpExecutor.run(app, "dumpsys batterystats")
                if (res != null) {
                    val parsed = BatteryStatsParser.parseBatteryStats(res.text)
                    if (parsed.valid) {
                        dump = parsed
                        source = res.source
                        prefs.lastDumpTs = now
                        prefs.lastDumpError = ""
                    } else {
                        prefs.lastDumpError = "dumpsys batterystats: пустой или нераспознанный вывод"
                    }
                } else {
                    prefs.lastDumpError = "dumpsys batterystats не выполнен"
                }
                val pr = DumpExecutor.run(app, "dumpsys power")
                if (pr != null) power = BatteryStatsParser.parsePower(pr.text)
            } catch (t: Throwable) {
                prefs.lastDumpError = t.message ?: t.javaClass.simpleName
            }
        } else {
            prefs.lastDumpError = when {
                status.directDump -> ""
                status.shizukuBinder -> "Shizuku: разрешение не выдано"
                else -> "Нет прав DUMP и Shizuku"
            }
        }

        // ---- derived base metrics ----
        val sotFromUsage = UsageCollector.screenOnMsSince(app, prefs.sessionStartTs, prefs.screenOnAtStart)
        val sotMs = if (sotFromUsage >= 0) sotFromUsage else prefs.trackedScreenMs(now)

        val capacity = when {
            r.capacityMah > 0.0 -> r.capacityMah
            dump?.capacityMah != null && dump.capacityMah!! > 0.0 -> dump.capacityMah!!
            prefs.lastCapacityMah > 0.0 -> prefs.lastCapacityMah
            else -> 5000.0
        }

        val deepPct: Double = dump?.deepSleepPct ?: run {
            val elapsed = SystemClock.elapsedRealtime()
            val total = elapsed - prefs.sessionStartElapsed
            if (total > 60_000L) {
                val deepNow = elapsed - SystemClock.uptimeMillis()
                val d = (deepNow - prefs.deepSleepBaseMs).coerceAtLeast(0L)
                (d * 100.0 / total).coerceIn(0.0, 100.0)
            } else {
                0.0
            }
        }

        val instPctH = if (r.currentKnown && capacity > 0.0) r.currentMa / capacity * 100.0 else 0.0
        val firstSnap = db.getFirstSnapshotSince(prefs.sessionStartTs)
        val hours = if (firstSnap != null) (now - firstSnap.ts) / 3_600_000.0 else 0.0
        val rate: Double = if (firstSnap != null && hours >= 0.2) {
            val drop = firstSnap.level - r.level
            when {
                drop > 0 -> drop / hours
                drop < 0 && r.charging -> drop / hours
                else -> if (r.charging) -instPctH else instPctH
            }
        } else {
            if (r.charging) -instPctH else instPctH
        }

        val signalStr = when {
            r.wifi -> "Wi-Fi"
            r.signalDbm != null -> "${r.signalDbm} дБм (${r.signalLevel}/4)"
            r.signalLevel >= 0 -> "${r.signalLevel}/4"
            else -> ""
        }

        // ---- consumers: cumulative deltas or UsageStats fallback ----
        val deltas = ArrayList<ConsumerDelta>()
        var topConsumer = "—"
        var topConsumerMah = 0.0
        var topWakelock = "—"
        val prevSnap = db.getPreviousSnapshot(now)
        val prevIdle = prevSnap?.takeIf {
            !it.screenOn && !it.charging && now - it.ts <= 45 * 60_000L
        }

        if (dump != null) {
            val d = dump!!
            // Absolute top consumer / wakelock for the snapshot card.
            val topUid = d.uids.filter { it.totalMah > 0.0 }.maxByOrNull { it.totalMah }
            if (topUid != null) {
                topConsumer = PackageResolver.resolveUid(app, topUid.uid).name
                topConsumerMah = topUid.totalMah
            }
            val topWl = d.partialWakeLocks.maxByOrNull { it.durationMs }
            if (topWl != null && topWl.durationMs > 0) {
                val owner = if (topWl.uid >= 0) PackageResolver.resolveUid(app, topWl.uid).name else ""
                topWakelock = DisplayNames.friendlyWakelock(topWl.name) +
                    if (owner.isNotEmpty() && owner != "—") " ($owner)" else ""
            } else if (power != null && power!!.activeWakeLocks.isNotEmpty()) {
                val aw = power!!.activeWakeLocks.first()
                topWakelock = DisplayNames.friendlyWakelock(aw.name) + " (активен)"
            }
            topWakelock = topWakelock.take(140)

            val current = buildCum(app, d)
            val prev = loadCum(prefs)
            val prevStart = prefs.cumStatsStartTs
            val startChanged = prevStart != 0L && d.statsStartTs != null &&
                abs(d.statsStartTs!! - prevStart) > 60_000L
            val curStart = d.statsStartTs ?: prevStart
            for ((key, cur) in current) {
                val p = prev[key]
                val reset = p == null || startChanged ||
                    cur.mahCum + 1e-6 < p.mahCum || cur.durCumMs + 1000L < p.durCumMs
                val dMah = if (reset) cur.mahCum else (cur.mahCum - p!!.mahCum).coerceAtLeast(0.0)
                val dDur = if (reset) cur.durCumMs else (cur.durCumMs - p!!.durCumMs).coerceAtLeast(0L)
                if (dMah <= 0.001 && dDur <= 500L) continue
                val breakdown = deltaBreakdown(cur.breakdown, if (reset) "" else p!!.breakdown, reset)
                deltas.add(ConsumerDelta(key, cur.name, cur.category, cur.uid, dMah, dDur, breakdown))
            }
            saveCum(prefs, current, curStart, now)
        } else {
            // Fallback: estimate app shares from UsageStats foreground time and level drop.
            if (prevSnap != null && !r.charging && !prevSnap.charging &&
                prevSnap.level > r.level && now - prevSnap.ts in 60_000L..(3 * 3600_000L)
            ) {
                val usedMah = (prevSnap.level - r.level) * capacity / 100.0
                val fgTimes = UsageCollector.appForegroundTimes(app, prevSnap.ts, now)
                val sumFg = fgTimes.values.sum()
                if (sumFg > 0L && usedMah > 0.0) {
                    for ((pkg, fgMs) in fgTimes) {
                        val share = fgMs.toDouble() / sumFg
                        val mah = usedMah * share
                        if (mah < 0.01) continue
                        val res = PackageResolver.resolvePackage(app, pkg)
                        deltas.add(
                            ConsumerDelta(
                                "pkg:" + pkg, res.name, Cat.APP, res.uid, mah, 0L,
                                "оценка по UsageStats: экран " + Fmt.dur(fgMs)
                            )
                        )
                    }
                }
            }
            val topDelta = deltas.filter { it.mah > 0.0 }.maxByOrNull { it.mah }
            if (topDelta != null) {
                topConsumer = topDelta.name
                topConsumerMah = topDelta.mah
            } else {
                val fg = UsageCollector.foregroundAppNow(app)
                if (fg != null) topConsumer = PackageResolver.resolvePackage(app, fg).name + " (на экране)"
            }
        }

        // ---- anomalies (idle only) ----
        val anomalies = ArrayList<AnomalyRow>()
        if (!r.charging && !r.screenOn) {
            val networkLabel = buildString {
                append(r.networkType)
                if (r.networkOperator.isNotBlank()) append(", ").append(r.networkOperator)
                if (signalStr.isNotEmpty()) append(", ").append(signalStr)
            }
            val topProc = if (topConsumer != "—") {
                topConsumer + if (topConsumerMah > 0.0) " (${Fmt.n1(topConsumerMah)} мАч)" else ""
            } else "—"
            val ctx = "Потребитель: $topProc. Сеть: $networkLabel. Wakelock: $topWakelock."

            fun addAnomaly(kind: String, severity: Int, title: String, detail: String) {
                if (now - prefs.lastAnomalyTs(kind) < ANOMALY_DEDUP_MS) return
                prefs.setLastAnomalyTs(kind, now)
                anomalies.add(
                    AnomalyRow(
                        ts = now, kind = kind, severity = severity, title = title, detail = detail,
                        currentMa = if (r.currentKnown) r.currentMa else 0.0,
                        tempC = r.tempC, level = r.level, network = networkLabel,
                        topConsumer = topProc, topWakelock = topWakelock
                    )
                )
            }

            if (r.currentKnown) {
                val jump = if (prevIdle != null && prevIdle.currentMa > 0.0)
                    r.currentMa - prevIdle.currentMa else 0.0
                if (r.currentMa >= IDLE_CURRENT_MA || jump >= IDLE_JUMP_MA) {
                    val sev = when {
                        r.currentMa >= 1200.0 || jump >= 800.0 -> 3
                        r.currentMa >= 900.0 || jump >= 500.0 -> 2
                        else -> 1
                    }
                    val why = ArrayList<String>()
                    if (r.currentMa >= IDLE_CURRENT_MA) {
                        why.add("ток ${Fmt.n1(r.currentMa)} мА в простое (порог ${IDLE_CURRENT_MA.toInt()} мА)")
                    }
                    if (jump >= IDLE_JUMP_MA && prevIdle != null) {
                        why.add("скачок +${Fmt.n1(jump)} мА к прошлому замеру в простое (${Fmt.n1(prevIdle.currentMa)} мА)")
                    }
                    addAnomaly("drain", sev, "Повышенный разряд в простое", why.joinToString("; ") + ". " + ctx)
                }
            }

            if (prevSnap != null && !prevSnap.charging && !prevSnap.screenOn) {
                val dtMs = now - prevSnap.ts
                val drop = prevSnap.level - r.level
                if (dtMs in 5 * 60_000L..(3 * 3600_000L) && drop > 0) {
                    val threshold = if (dtMs >= 30 * 60_000L) 3 else 2
                    if (drop >= threshold) {
                        val perHour = drop / (dtMs / 3_600_000.0)
                        val sev = when {
                            perHour >= 12.0 || drop >= 5 -> 3
                            drop >= 4 || perHour >= 7.0 -> 2
                            else -> 1
                        }
                        addAnomaly(
                            "level_drop", sev, "Резкое падение заряда",
                            "Уровень упал на $drop% (${prevSnap.level}% → ${r.level}%) за ${Fmt.dur(dtMs)} " +
                                "≈ ${Fmt.n1(perHour)}%/ч. " + ctx
                        )
                    }
                }
            }

            val rise = if (prevIdle != null && prevIdle.tempC > 0.0 && r.tempC > 0.0)
                r.tempC - prevIdle.tempC else 0.0
            if (r.tempC >= IDLE_TEMP_C || rise >= IDLE_TEMP_RISE_C) {
                val sev = when {
                    r.tempC >= 41.0 || rise >= 3.0 -> 3
                    r.tempC >= 39.5 || rise >= 2.0 -> 2
                    else -> 1
                }
                val parts = ArrayList<String>()
                if (r.tempC >= IDLE_TEMP_C) parts.add("температура ${Fmt.n1(r.tempC)}°C в простое")
                if (rise >= IDLE_TEMP_RISE_C && prevIdle != null) {
                    parts.add("рост +${Fmt.n1(rise)}°C к прошлому замеру в простое (${Fmt.n1(prevIdle.tempC)}°C)")
                }
                addAnomaly("heat", sev, "Нагрев в простое", parts.joinToString("; ") + ". " + ctx)
            }
        }

        // ---- persist ----
        val snapshot = SnapshotRow(
            ts = now,
            level = r.level,
            tempC = round1(r.tempC),
            voltageV = round2(r.voltageV),
            currentMa = round1(if (r.currentKnown) r.currentMa else 0.0),
            powerW = round2(r.powerW),
            capacityMah = round1(capacity),
            chargeCounterMah = round1(r.chargeCounterMah),
            charging = r.charging,
            chargeSource = r.chargeSource,
            screenOn = r.screenOn,
            networkType = r.networkType,
            networkSignal = signalStr,
            networkOperator = r.networkOperator,
            signalLevel = r.signalLevel,
            sotMs = sotMs,
            deepSleepPct = round1(deepPct),
            dischargeRatePctH = round2(rate),
            topConsumer = topConsumer,
            topConsumerMah = round1(topConsumerMah),
            topWakelock = topWakelock,
            statsStartTs = dump?.statsStartTs ?: 0L,
            source = source
        )
        val id = db.insertSnapshot(snapshot)
        val saved = snapshot.copy(id = id)
        db.insertConsumers(id, now, deltas)
        for (a in anomalies) db.insertAnomaly(a)
        prefs.saveLatest(saved)
        prefs.lastSource = source

        if (now - prefs.lastPruneTs > PRUNE_INTERVAL_MS) {
            prefs.lastPruneTs = now
            try {
                db.prune(now - KEEP_SNAPSHOTS_MS, now - KEEP_SNAPSHOTS_MS, now - KEEP_ANOMALIES_MS)
            } catch (_: Throwable) {
            }
        }
        CollectResult(saved, anomalies.size, deltas.size)
    }

    // ------------------------------------------------------------ cumulative state

    private fun buildCum(app: Context, d: BatteryStatsDump): LinkedHashMap<String, CumItem> {
        val map = LinkedHashMap<String, CumItem>()
        for (c in d.components) {
            val meta = DisplayNames.componentMeta(c.id)
            val key = "c:" + c.id
            val apps = if (c.appsMah > 0.004) c.appsMah else 0.0
            map[key] = CumItem(
                key, meta.name, meta.category, -1, c.deviceMah, c.durationMs,
                "apps|" + raw(apps)
            )
        }
        val wlByUid = HashMap<Int, Long>()
        for (w in d.partialWakeLocks) {
            if (w.uid >= 0 && w.durationMs > 0) {
                wlByUid[w.uid] = (wlByUid[w.uid] ?: 0L) + w.durationMs
            }
        }
        for (u in d.uids) {
            val res = PackageResolver.resolveUid(app, u.uid)
            val key = "u:" + u.uid
            val br = "st|" + raw(u.fgMah) + "|" + raw(u.bgMah) + "|" + raw(u.fgsMah) + "|" + raw(u.cachedMah)
            map[key] = CumItem(key, res.name, res.category, u.uid, u.totalMah, wlByUid[u.uid] ?: 0L, br)
        }
        for (w in d.partialWakeLocks) {
            if (w.durationMs <= 0) continue
            val owner = if (w.uid >= 0) PackageResolver.resolveUid(app, w.uid).name else "?"
            val name = DisplayNames.friendlyWakelock(w.name)
            val key = "w:" + w.rawUid.ifEmpty { w.uid.toString() } + ":" + w.name
            if (map.containsKey(key)) continue
            map[key] = CumItem(
                key, name, Cat.WAKELOCK, w.uid, 0.0, w.durationMs,
                "wl|" + w.count + "|" + owner
            )
        }
        for (w in d.kernelWakeLocks) {
            if (w.durationMs <= 0) continue
            val key = "k:" + w.name
            if (map.containsKey(key)) continue
            map[key] = CumItem(
                key, w.name.take(80), Cat.KERNEL_WL, -1, 0.0, w.durationMs,
                "wl|" + w.count + "|"
            )
        }
        return map
    }

    private fun loadCum(prefs: Prefs): Map<String, CumItem> {
        val rawJson = prefs.cumStateJson
        if (rawJson.isEmpty()) return emptyMap()
        val out = HashMap<String, CumItem>()
        try {
            val o = JSONObject(rawJson)
            val keys = o.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = o.optJSONArray(key) ?: continue
                val mah = arr.optDouble(0, 0.0).let { v -> if (v.isNaN()) 0.0 else v }
                val dur = arr.optDouble(1, 0.0).let { v -> if (v.isNaN()) 0.0 else v }.toLong()
                val br = arr.optString(2, "")
                // name/category are not needed for delta math; they come from the fresh dump.
                out[key] = CumItem(key, "", "", -1, mah, dur, br)
            }
        } catch (_: Throwable) {
            return emptyMap()
        }
        return out
    }

    private fun saveCum(prefs: Prefs, current: Map<String, CumItem>, startTs: Long, now: Long) {
        try {
            val o = JSONObject()
            for ((key, c) in current) {
                val arr = JSONArray()
                arr.put(round4(c.mahCum))
                arr.put(c.durCumMs.toDouble())
                arr.put(c.breakdown)
                o.put(key, arr)
            }
            prefs.cumStateJson = o.toString()
            prefs.cumStatsStartTs = startTs
            prefs.cumTs = now
        } catch (_: Throwable) {
        }
    }

    private fun deltaBreakdown(cur: String, prev: String, reset: Boolean): String {
        val c = cur.split('|')
        val p = prev.split('|')
        return when (c.getOrNull(0)) {
            "st" -> {
                val labels = arrayOf("fg", "bg", "fgs", "cached")
                val parts = ArrayList<String>()
                for (i in 1..4) {
                    val cv = c.getOrNull(i)?.toDoubleOrNull() ?: 0.0
                    val pv = if (!reset) p.getOrNull(i)?.toDoubleOrNull() ?: 0.0 else 0.0
                    val dv = if (cv >= pv) cv - pv else cv
                    if (dv >= 0.01) parts.add(labels[i - 1] + " " + Fmt.n1(dv))
                }
                parts.joinToString(" · ")
            }
            "apps" -> {
                val cv = c.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                val pv = if (!reset) p.getOrNull(1)?.toDoubleOrNull() ?: 0.0 else 0.0
                val dv = if (cv >= pv) cv - pv else cv
                if (dv >= 0.01) "приложения: " + Fmt.n1(dv) + " мАч" else ""
            }
            "wl" -> {
                val cv = c.getOrNull(1)?.toIntOrNull() ?: 0
                val pv = if (!reset) p.getOrNull(1)?.toIntOrNull() ?: 0 else 0
                val dv = if (cv >= pv) cv - pv else cv
                val owner = c.getOrNull(2).orEmpty()
                val bits = ArrayList<String>()
                if (owner.isNotEmpty()) bits.add("владелец: " + owner)
                if (dv > 0) bits.add("$dv раз")
                bits.joinToString(" · ")
            }
            else -> ""
        }
    }

    private fun raw(v: Double): String = String.format(java.util.Locale.US, "%.5f", v)
    private fun round1(v: Double): Double = (v * 10.0).roundToLong() / 10.0
    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    private fun round4(v: Double): Double = (v * 10000.0).roundToLong() / 10000.0
}
