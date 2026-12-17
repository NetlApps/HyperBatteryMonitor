package com.batterymonitor.hyper.collect

import com.batterymonitor.hyper.model.ActiveWakeLock
import com.batterymonitor.hyper.model.BatteryStatsDump
import com.batterymonitor.hyper.model.ComponentEstimate
import com.batterymonitor.hyper.model.PowerInfo
import com.batterymonitor.hyper.model.UidEstimate
import com.batterymonitor.hyper.model.WakeLockEstimate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Parses `dumpsys batterystats` (Android 12-16 / HyperOS, both the new
 * BatteryUsageStats format and the older BatteryStatsHelper format) and `dumpsys power`.
 */
object BatteryStatsParser {

    private const val NUM = "(-?[0-9](?:[0-9.,]*[0-9])?)"

    private val uidLineRe = Regex("^(?i)uid\\s+(\\S+):\\s+$NUM\\b(.*)$")
    private val newGlobalRe = Regex(
        "^([A-Za-z_][A-Za-z0-9_()\\-]*):\\s+$NUM(?:\\s*\\[[^\\]]*\\])?\\s+apps:\\s+$NUM(?:\\s+duration:\\s*(.+))?$"
    )
    private val oldGlobalRe = Regex("^([A-Za-z_][A-Za-z0-9 _\\-]*):\\s+$NUM\\s*$")
    private val processStateRe = Regex("\\b(fg|bg|fgs|cached):\\s+$NUM")
    private val stateWithDurationRe = Regex(
        "\\b(?:fg|bg|fgs|cached):\\s*$NUM(?:\\s*\\(\\s*\\d+\\s*(?:ms|d|h|m|s)\\b[^)]*\\))?"
    )
    private val parenthesizedRe = Regex("\\(([^)]*)\\)")
    private val breakdownRe = Regex("([A-Za-z_][A-Za-z0-9_ ]*?):\\s+$NUM")
    private val uidComponentRe = Regex("(?<![:\\w])([a-z_]+)=(\\d[0-9.,]*)")
    private val partialWlRe = Regex(
        "^Wake lock\\s+(\\S+)\\s+(.+?):\\s+([0-9dhms\\s]+?)\\s*\\((\\d+) times\\)"
    )
    private val kernelWlRe = Regex(
        "^Kernel Wake lock\\s+(.+?):\\s+([0-9dhms\\s]+?)\\s*\\((\\d+) times\\)"
    )
    private val wakeupReasonRe = Regex(
        "^Wakeup reason\\s+(.+?):\\s+([0-9dhms\\s]+?)\\s*\\((\\d+) times\\)"
    )
    private val timeOnBatteryRe = Regex(
        "^Time on battery:\\s*(.*?)\\s*realtime,\\s*(.*?)\\s*uptime\\b(.*)$"
    )
    private val durationTokenRe = Regex("(\\d+)\\s*(ms|d|h|m|s)")

    private val stopPrefixes = arrayOf(
        "Per-app", "All partial wake locks", "All kernel wake locks", "All wakeup reasons",
        "Kernel Wake lock", "Wakeup reason", "Bluetooth total", "CONNECTIVITY POWER",
        "Device battery use", "Memory Stats", "Resource Power Manager", "CPU freqs",
        "Statistics since", "Battery History", "Daily stats", "Per-PID Stats",
        "Bluetooth scan time", "Mobile network", "Wi-Fi", "Wifi"
    )

    fun parseBatteryStats(text: String): BatteryStatsDump {
        val lines = text.split('\n')
        var capacityMah: Double? = null
        var computedDrain: Double? = null
        var actualDrain: Double? = null
        var dischargeMah: Double? = null
        var statsStartTs: Long? = null
        var realtimeMs = 0L
        var uptimeMs = 0L
        var timeOnBatteryMs = 0L
        var deepSleepPct: Double? = null
        var screenOnMs = 0L
        var screenOffMs = 0L
        val components = ArrayList<ComponentEstimate>()
        val uids = ArrayList<UidEstimate>()
        var hasEstimated = false

        // ---- "Estimated power use (mAh):" block ----
        val estIdx = lines.indexOfFirst { it.contains("Estimated power use (mAh):") }
        if (estIdx >= 0) {
            hasEstimated = true
            var i = estIdx + 1
            var parsedAny = false
            var inStateBreakdown = false
            while (i < lines.size) {
                val raw = lines[i]
                val t = raw.trim()
                if (t.isEmpty()) {
                    val next = nextNonEmpty(lines, i + 1)?.trim()
                    if (parsedAny && (next == null || !uidLineRe.matches(next))) break
                    i++
                    continue
                }
                val uidMatch = uidLineRe.matchEntire(t)
                if (uidMatch != null) {
                    inStateBreakdown = false
                    val rawUid = uidMatch.groupValues[1]
                    val total = parseNum(uidMatch.groupValues[2])
                    val rest = uidMatch.groupValues[3]
                    val uid = parseUidToken(rawUid)
                    if (total != null && uid >= 0) {
                        var fg = 0.0
                        var bg = 0.0
                        var fgs = 0.0
                        var cached = 0.0
                        // States may carry a duration in parentheses: "bg: 17.9 (21m 56s 970ms)".
                        for (m in processStateRe.findAll(rest)) {
                            val v = parseNum(m.groupValues[2]) ?: 0.0
                            when (m.groupValues[1]) {
                                "fg" -> fg = v
                                "bg" -> bg = v
                                "fgs" -> fgs = v
                                "cached" -> cached = v
                            }
                        }
                        val comps = LinkedHashMap<String, Double>()
                        // Legacy layout: component breakdown inside parentheses, e.g. "( cpu: 10.0 screen: 15.3 )".
                        // Strip state values with their duration parens first so they are not mistaken for components.
                        val leftover = stateWithDurationRe.replace(rest, " ")
                        for (p in parenthesizedRe.findAll(leftover)) {
                            for (m in breakdownRe.findAll(p.groupValues[1])) {
                                val id = DisplayNames.normalizeComponentId(m.groupValues[1])
                                val v = parseNum(m.groupValues[2]) ?: continue
                                if (id.isNotBlank()) comps[id] = (comps[id] ?: 0.0) + v
                            }
                        }
                        // Android 12+ layout: the aggregate component breakdown is on the next indented
                        // line as "screen=64.3 cpu=61.5 cpu:fg=41.1 ..."; state-split lines start with "(".
                        if (comps.isEmpty()) {
                            val nl = lines.getOrNull(i + 1)
                            if (nl != null) {
                                val nt = nl.trim()
                                if ((nl.startsWith(" ") || nl.startsWith("\t")) && nt.contains('=') && !nt.startsWith("(")) {
                                    for (m in uidComponentRe.findAll(nt)) {
                                        val id = DisplayNames.normalizeComponentId(m.groupValues[1])
                                        val v = parseNum(m.groupValues[2]) ?: continue
                                        if (id.isNotBlank()) comps[id] = (comps[id] ?: 0.0) + v
                                    }
                                }
                            }
                        }
                        uids.add(UidEstimate(uid, rawUid, total, fg, bg, fgs, cached, comps))
                        parsedAny = true
                    }
                    i++
                    continue
                }
                if (inStateBreakdown) {
                    // Indented rows of the "(on battery, screen on)" per-state sub-blocks
                    // repeat the same component ids with partial values: skip them.
                    if (!raw.startsWith(" ") && !raw.startsWith("\t")) break
                    if (stopPrefixes.any { t.startsWith(it) && !t.startsWith("Wake lock") }) break
                    i++
                    continue
                }
                if (t.startsWith("(")) {
                    inStateBreakdown = true
                    i++
                    continue
                }
                if (stopPrefixes.any { t.startsWith(it) && !t.startsWith("Wake lock") }) break
                if (!raw.startsWith(" ") && !raw.startsWith("\t") && parsedAny) break

                if (t.startsWith("Capacity:")) {
                    Regex("Capacity:\\s+$NUM").find(t)?.let { capacityMah = parseNum(it.groupValues[1]) }
                    Regex("Computed drain:\\s+$NUM").find(t)?.let { computedDrain = parseNum(it.groupValues[1]) }
                    Regex("actual drain:\\s+$NUM").find(t)?.let { actualDrain = parseNum(it.groupValues[1]) }
                    i++
                    continue
                }
                if (t == "Global" || t.startsWith("Global ")) {
                    i++
                    continue
                }
                val newGlobal = newGlobalRe.matchEntire(t)
                if (newGlobal != null) {
                    val label = newGlobal.groupValues[1]
                    val dev = parseNum(newGlobal.groupValues[2]) ?: 0.0
                    val apps = parseNum(newGlobal.groupValues[3]) ?: 0.0
                    val durStr = newGlobal.groupValues.getOrNull(4)?.trim().orEmpty()
                    val dur = if (durStr.isNotEmpty()) parseDurationMs(durStr) else 0L
                    val id = DisplayNames.normalizeComponentId(label.substringBefore('('))
                    if (id.isNotBlank()) {
                        components.add(ComponentEstimate(id, label, dev, apps, dur))
                        parsedAny = true
                    }
                    i++
                    continue
                }
                // Older format: "Screen: 12.3" directly inside estimated power block
                if (uids.isEmpty() && !t.contains("apps:") && !t.startsWith("Uid") && !t.startsWith("UID")) {
                    val oldGlobal = oldGlobalRe.matchEntire(t)
                    if (oldGlobal != null) {
                        val rawLabel = oldGlobal.groupValues[1].trim()
                        val v = parseNum(oldGlobal.groupValues[2]) ?: 0.0
                        if (!rawLabel.equals("Capacity", true) && !rawLabel.contains("drain", true)) {
                            val id = DisplayNames.normalizeComponentId(rawLabel)
                            components.add(ComponentEstimate(id, rawLabel, v, 0.0, 0L))
                            parsedAny = true
                        }
                        i++
                        continue
                    }
                }
                if (parsedAny && !raw.startsWith("    ")) break
                i++
            }
        }

        // ---- Summary lines from "Statistics since last charge" ----
        for (line in lines) {
            val t = line.trim()
            when {
                t.startsWith("Start clock time:") && statsStartTs == null -> {
                    val v = t.substringAfter("Start clock time:").trim()
                    statsStartTs = parseClockTime(v)
                }
                t.startsWith("Time on battery:") -> {
                    val m = timeOnBatteryRe.matchEntire(t)
                    if (m != null) {
                        // Format: "Time on battery: <realtime dur> (<x>%) realtime, <uptime dur> (<y>%) uptime"
                        timeOnBatteryMs = parseDurationMs(m.groupValues[1].substringBefore("("))
                        realtimeMs = timeOnBatteryMs
                        uptimeMs = parseDurationMs(m.groupValues[2].substringBefore("("))
                        if (realtimeMs > 0) {
                            deepSleepPct = ((realtimeMs - uptimeMs).coerceAtLeast(0L) * 100.0 / realtimeMs)
                                .coerceIn(0.0, 100.0)
                        }
                    }
                }
                t.startsWith("Screen on:") -> {
                    val v = t.substringAfter("Screen on:").trim().substringBefore("(")
                    screenOnMs = parseDurationMs(v)
                }
                t.startsWith("Screen off:") -> {
                    val v = t.substringAfter("Screen off:").trim().substringBefore("(")
                    screenOffMs = parseDurationMs(v)
                }
                t.startsWith("Discharge:") -> {
                    Regex("^Discharge:\\s+$NUM\\s*mAh").find(t)?.let {
                        dischargeMah = parseNum(it.groupValues[1])
                    }
                }
            }
        }

        // ---- Wake locks ----
        val partial = parseWakeLockSection(lines, "All partial wake locks:", kernel = false)
        val kernel = parseWakeLockSection(lines, "All kernel wake locks:", kernel = true)
        val wakeup = parseWakeupReasons(lines)

        return BatteryStatsDump(
            capacityMah = capacityMah,
            computedDrainMah = computedDrain,
            actualDrainMah = actualDrain,
            dischargeMah = dischargeMah,
            statsStartTs = statsStartTs,
            timeOnBatteryMs = timeOnBatteryMs,
            realtimeOnBatteryMs = realtimeMs,
            uptimeOnBatteryMs = uptimeMs,
            deepSleepPct = deepSleepPct,
            screenOnMs = screenOnMs,
            screenOffMs = screenOffMs,
            components = components,
            uids = uids,
            partialWakeLocks = partial,
            kernelWakeLocks = kernel,
            wakeupReasons = wakeup,
            hasEstimatedPower = hasEstimated && (components.isNotEmpty() || uids.isNotEmpty())
        )
    }

    // ---------------------------------------------------------------- dumpsys power

    fun parsePower(text: String): PowerInfo {
        val lines = text.split('\n')
        var wakefulness = ""
        var displayState = ""
        val active = ArrayList<ActiveWakeLock>()
        val blockers = ArrayList<String>()
        var section = 0

        for (line in lines) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (wakefulness.isEmpty()) {
                Regex("mWakefulness=(\\w+)").find(t)?.let { wakefulness = it.groupValues[1] }
            }
            if (displayState.isEmpty()) {
                Regex("Display Power: state=(\\w+)").find(t)?.let { displayState = it.groupValues[1] }
            }
            val indented = line.startsWith(" ") || line.startsWith("\t")
            if (t.startsWith("Wake Locks:")) {
                section = 1
                continue
            }
            if (t.startsWith("Suspend Blockers:")) {
                section = 2
                continue
            }
            if (!indented) {
                section = 0
                continue
            }
            if (section == 1) {
                val nameMatch = Regex("'([^']+)'").find(t)
                if (nameMatch != null) {
                    val name = nameMatch.groupValues[1]
                    val type = Regex("\\b([A-Z_]+_WAKE_LOCK)\\b").find(t)?.groupValues?.get(1)
                        ?: "PARTIAL_WAKE_LOCK"
                    val uid = Regex("uid=(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                    active.add(ActiveWakeLock(name, uid, type))
                }
            } else if (section == 2) {
                if (blockers.size < 12) blockers.add(t.take(80))
            }
        }
        return PowerInfo(wakefulness, displayState, active, blockers)
    }

    // ---------------------------------------------------------------- helpers

    private fun parseWakeLockSection(
        lines: List<String>,
        header: String,
        kernel: Boolean
    ): List<WakeLockEstimate> {
        val out = ArrayList<WakeLockEstimate>()
        val idx = lines.indexOfFirst { it.trim().startsWith(header) }
        if (idx < 0) return out
        var i = idx + 1
        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            if (t.isEmpty()) {
                if (out.isNotEmpty()) break
                i++
                continue
            }
            if (!raw.startsWith(" ") && !raw.startsWith("\t")) break
            if (kernel) {
                val m = kernelWlRe.find(t)
                if (m != null) {
                    out.add(
                        WakeLockEstimate(
                            uid = -1,
                            rawUid = "",
                            name = m.groupValues[1].trim(),
                            durationMs = parseDurationMs(m.groupValues[2]),
                            count = m.groupValues[3].toIntOrNull() ?: 0,
                            kernel = true
                        )
                    )
                } else if (out.isNotEmpty()) break
            } else {
                val m = partialWlRe.find(t)
                if (m != null) {
                    val rawUid = m.groupValues[1]
                    out.add(
                        WakeLockEstimate(
                            uid = parseUidToken(rawUid),
                            rawUid = rawUid,
                            name = m.groupValues[2].trim(),
                            durationMs = parseDurationMs(m.groupValues[3]),
                            count = m.groupValues[4].toIntOrNull() ?: 0,
                            kernel = false
                        )
                    )
                } else if (out.isNotEmpty()) break
            }
            i++
        }
        return out
    }

    private fun parseWakeupReasons(lines: List<String>): List<WakeLockEstimate> {
        val out = ArrayList<WakeLockEstimate>()
        val idx = lines.indexOfFirst { it.trim().startsWith("All wakeup reasons:") }
        if (idx < 0) return out
        var i = idx + 1
        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            if (t.isEmpty()) {
                if (out.isNotEmpty()) break
                i++
                continue
            }
            if (!raw.startsWith(" ") && !raw.startsWith("\t")) break
            val m = wakeupReasonRe.find(t)
            if (m != null) {
                out.add(
                    WakeLockEstimate(
                        uid = -1, rawUid = "", name = m.groupValues[1].trim(),
                        durationMs = parseDurationMs(m.groupValues[2]),
                        count = m.groupValues[3].toIntOrNull() ?: 0, kernel = true
                    )
                )
            } else if (out.isNotEmpty()) break
            i++
        }
        return out
    }

    private fun nextNonEmpty(lines: List<String>, from: Int): String? {
        var i = from
        while (i < lines.size) {
            if (lines[i].isNotBlank()) return lines[i]
            i++
        }
        return null
    }

    fun parseUidToken(token: String): Int {
        val t = token.trim()
        t.toIntOrNull()?.let { return it }
        Regex("^u(\\d+)a(\\d+)$").matchEntire(t)?.let {
            val user = it.groupValues[1].toIntOrNull() ?: 0
            val app = it.groupValues[2].toIntOrNull() ?: return -1
            return user * 100000 + 10000 + app
        }
        Regex("^u(\\d+)i(\\d+)$").matchEntire(t)?.let {
            val user = it.groupValues[1].toIntOrNull() ?: 0
            val iso = it.groupValues[2].toIntOrNull() ?: return -1
            return user * 100000 + 90000 + iso
        }
        return -1
    }

    fun parseDurationMs(s: String): Long {
        var total = 0L
        for (m in durationTokenRe.findAll(s)) {
            val n = m.groupValues[1].toLongOrNull() ?: 0L
            total += when (m.groupValues[2]) {
                "d" -> n * 86_400_000L
                "h" -> n * 3_600_000L
                "m" -> n * 60_000L
                "s" -> n * 1_000L
                "ms" -> n
                else -> 0L
            }
        }
        return total
    }

    fun parseNum(s: String): Double? {
        var t = s.trim().replace(" ", "").trimEnd(',', '.')
        if (t.isEmpty()) return null
        t = if (t.contains(',') && !t.contains('.')) t.replace(',', '.') else t.replace(",", "")
        return t.toDoubleOrNull()
    }

    private fun parseClockTime(v: String): Long? {
        val cleaned = v.trim()
        if (cleaned.isEmpty() || cleaned.startsWith("1970")) return null
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US)
            fmt.isLenient = false
            val d: Date = fmt.parse(cleaned) ?: return null
            val ts = d.time
            val now = System.currentTimeMillis()
            if (ts > now + 5 * 60_000L) return null
            if (abs(now - ts) > 40L * 24 * 3600_000L) return null
            ts
        } catch (t: Throwable) {
            null
        }
    }
}
