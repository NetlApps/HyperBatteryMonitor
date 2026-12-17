package com.batterymonitor.hyper

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Compact formatting helpers shared by the UI and the exporter. */
object Fmt {
    fun n1(v: Double): String = String.format(Locale.US, "%.1f", v)
    fun n2(v: Double): String = String.format(Locale.US, "%.2f", v)
    fun n3(v: Double): String = String.format(Locale.US, "%.3f", v)

    /** Human byte size: "512 Б", "843.2 КБ", "2.8 МБ". */
    fun bytes(b: Long): String = when {
        b <= 0L -> "—"
        b < 1024L -> "$b Б"
        b < 1024L * 1024L -> n1(b / 1024.0) + " КБ"
        else -> n1(b / (1024.0 * 1024.0)) + " МБ"
    }

    /** Human duration like "1 ч 23 мин" / "12 мин 30 с" / "45 с". */
    fun dur(ms: Long): String {
        val m = ms.coerceAtLeast(0L)
        val totalSec = m / 1000
        val h = totalSec / 3600
        val min = (totalSec % 3600) / 60
        val sec = totalSec % 60
        return when {
            h > 0 && min > 0 -> "$h ч $min мин"
            h > 0 -> "$h ч"
            min > 0 && sec > 0 && h == 0L && totalSec < 600 -> "$min мин $sec с"
            min > 0 -> "$min мин"
            else -> "$sec с"
        }
    }

    /** Short duration for table cells: "2ч 15м", "45с", "0м". */
    fun durShort(ms: Long): String {
        val m = ms.coerceAtLeast(0L)
        val totalSec = m / 1000
        if (totalSec <= 0L) return "0"
        val h = totalSec / 3600
        val min = (totalSec % 3600) / 60
        val sec = totalSec % 60
        return when {
            h > 0 -> "$h" + "ч " + "%02d".format(Locale.US, min) + "м"
            min > 0 -> "${min}м " + "%02d".format(Locale.US, sec) + "с"
            else -> "${sec}с"
        }
    }

    private val timeFmt = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    private val dateTimeFmt = ThreadLocal.withInitial { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    private val fullFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
    private val fileFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()) }

    fun time(ts: Long): String = timeFmt.get()!!.format(Date(ts))
    fun dateTime(ts: Long): String = dateTimeFmt.get()!!.format(Date(ts))
    fun full(ts: Long): String = fullFmt.get()!!.format(Date(ts))
    fun fileStamp(ts: Long): String = fileFmt.get()!!.format(Date(ts))

    fun relative(ts: Long, now: Long = System.currentTimeMillis()): String {
        val d = (now - ts).coerceAtLeast(0L)
        return when {
            d < 60_000L -> "только что"
            d < 3600_000L -> "${d / 60_000L} мин назад"
            d < 24 * 3600_000L -> "${d / 3600_000L} ч назад"
            else -> "${d / (24 * 3600_000L)} дн назад"
        }
    }
}
