package com.batterymonitor.hyper.collect

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/**
 * UsageStatsManager helpers: screen-on time (SoT) and foreground-app data.
 * Works only when the user granted "Usage access"; all calls fail soft.
 */
object UsageCollector {

    fun hasUsageAccess(ctx: Context): Boolean {
        return try {
            val appOps = ctx.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Screen-interactive time in [startTs, now] using UsageEvents.
     * Returns -1 when usage access is unavailable, otherwise ms (may be 0).
     */
    fun screenOnMsSince(ctx: Context, startTs: Long, screenOnAtStart: Boolean): Long {
        if (!hasUsageAccess(ctx)) return -1L
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return -1L
        val now = System.currentTimeMillis()
        return try {
            val events = usm.queryEvents(startTs, now) ?: return -1L
            val e = UsageEvents.Event()
            var on = screenOnAtStart
            var last = startTs
            var total = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                when (e.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> {
                        if (!on) {
                            on = true
                            last = e.timeStamp
                        }
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                    UsageEvents.Event.DEVICE_SHUTDOWN -> {
                        if (on) {
                            total += (e.timeStamp - last).coerceAtLeast(0L)
                            on = false
                        }
                    }
                }
            }
            if (on) total += (now - last).coerceAtLeast(0L)
            total.coerceAtLeast(0L)
        } catch (t: Throwable) {
            -1L
        }
    }

    /** Package name of the most recent foreground app (excluding this app), or null. */
    fun foregroundAppNow(ctx: Context, lookbackMs: Long = 20 * 60_000L): String? {
        if (!hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        return try {
            val events = usm.queryEvents(now - lookbackMs, now)
            val e = UsageEvents.Event()
            var pkg: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                    val p = e.packageName
                    if (!p.isNullOrBlank() && p != ctx.packageName) pkg = p
                }
            }
            pkg
        } catch (t: Throwable) {
            null
        }
    }

    /** Foreground time per package in the interval (for fallback estimates). */
    fun appForegroundTimes(ctx: Context, startTs: Long, endTs: Long): Map<String, Long> {
        if (!hasUsageAccess(ctx)) return emptyMap()
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val out = HashMap<String, Long>()
        try {
            val stats = usm.queryAndAggregateUsageStats(startTs, endTs) ?: return emptyMap()
            for ((pkg, st) in stats) {
                if (pkg == ctx.packageName) continue
                val fg = st.totalTimeInForeground
                if (fg > 0) out[pkg] = fg
            }
        } catch (t: Throwable) {
            return emptyMap()
        }
        return out
    }
}
