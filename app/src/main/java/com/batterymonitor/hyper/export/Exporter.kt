package com.batterymonitor.hyper.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.batterymonitor.hyper.Fmt
import com.batterymonitor.hyper.Prefs
import com.batterymonitor.hyper.data.Db
import com.batterymonitor.hyper.model.AnomalyRow
import com.batterymonitor.hyper.model.Cat
import com.batterymonitor.hyper.model.ConsumerAgg
import com.batterymonitor.hyper.model.SnapshotRow
import java.io.File

enum class ExportFormat(val ext: String, val mime: String, val label: String) {
    CSV("csv", "text/csv", "CSV"),
    TXT("txt", "text/plain", "TXT")
}

data class ExportResult(
    val format: ExportFormat,
    val fileName: String,
    val publicPath: String?,
    val uri: Uri?,
    val fallbackFilePath: String?,
    val content: String,
    val ok: Boolean,
    val error: String? = null
)

object Exporter {

    private const val DIR_NAME = "HyperBatteryMonitor"
    private const val MAX_SNAPSHOTS = 5000

    fun build(ctx: Context, fmt: ExportFormat): ExportResult {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val db = Db.get(app)
        val now = System.currentTimeMillis()
        val sessionStart = prefs.sessionStartTs.takeIf { it > 0L } ?: 0L
        val snapshots = db.getSnapshotsSince(sessionStart, MAX_SNAPSHOTS)
        val consumers = db.getConsumersSince(sessionStart).sortedByDescending { it.mah }
        val anomalies = db.getAnomalies(500).filter { it.ts >= sessionStart }
        val latest = snapshots.lastOrNull() ?: prefs.loadLatest()
        val content = if (fmt == ExportFormat.CSV) {
            buildCsv(prefs, sessionStart, snapshots, consumers, anomalies, now)
        } else {
            buildTxt(prefs, sessionStart, snapshots, consumers, anomalies, now, latest)
        }
        val name = "battery-session-" + Fmt.fileStamp(now) + "." + fmt.ext
        val bytes = content.toByteArray(Charsets.UTF_8)
        var uri: Uri? = null
        var err: String? = null
        try {
            uri = saveToDownloads(app, name, fmt.mime, bytes)
            if (uri == null) err = "MediaStore вернул пустой URI"
        } catch (t: Throwable) {
            err = t.message ?: t.javaClass.simpleName
        }
        var fallbackPath: String? = null
        if (uri == null) {
            try {
                val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, DIR_NAME)
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, name)
                f.writeBytes(bytes)
                fallbackPath = f.absolutePath
            } catch (t: Throwable) {
                if (err == null) err = t.message ?: t.javaClass.simpleName
            }
        }
        return ExportResult(
            format = fmt,
            fileName = name,
            publicPath = if (uri != null) "Download/$DIR_NAME/$name" else null,
            uri = uri,
            fallbackFilePath = fallbackPath,
            content = content,
            ok = uri != null || fallbackPath != null,
            error = err
        )
    }

    private fun saveToDownloads(ctx: Context, name: String, mime: String, bytes: ByteArray): Uri? {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DIR_NAME)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return uri
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
            throw t
        }
    }

    /** Share intent: MediaStore URI when the file was saved, otherwise plain text. */
    fun shareIntent(res: ExportResult): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = res.format.mime
            putExtra(Intent.EXTRA_SUBJECT, "Battery Monitor: " + res.fileName)
            if (res.uri != null) {
                putExtra(Intent.EXTRA_STREAM, res.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                putExtra(Intent.EXTRA_TEXT, res.content.take(200_000))
            }
        }
        return Intent.createChooser(send, "Поделиться экспортом")
    }

    // ------------------------------------------------------------ CSV

    private fun csv(s: String): String {
        val needsQuote = s.any { it == ';' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    private fun row(vararg cells: Any?): String = cells.joinToString(";") { csv(it?.toString() ?: "") }

    private fun buildCsv(
        prefs: Prefs,
        sessionStart: Long,
        snapshots: List<SnapshotRow>,
        consumers: List<ConsumerAgg>,
        anomalies: List<AnomalyRow>,
        now: Long
    ): String {
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM so Excel opens Cyrillic correctly
        sb.append(row("# HyperBatteryMonitor — экспорт сессии")).append('\n')
        sb.append(row("# Сформировано", Fmt.full(now))).append('\n')
        if (sessionStart > 0L) sb.append(row("# Начало сессии", Fmt.full(sessionStart))).append('\n')
        sb.append(row("# Последний источник данных", prefs.lastSource)).append('\n')
        sb.append(row("# Разделитель", ";")).append('\n')
        sb.append('\n')
        sb.append(row("Снимки")).append('\n')
        sb.append(
            row(
                "ts_iso", "ts_ms", "level_pct", "temp_c", "voltage_v", "current_ma", "power_w",
                "capacity_mah", "charge_counter_mah", "charging", "charge_source", "screen_on",
                "network_type", "network_signal", "network_operator", "signal_level", "sot_ms",
                "deep_sleep_pct", "discharge_rate_pct_h", "top_consumer", "top_consumer_mah",
                "top_wakelock", "stats_start_ts", "source"
            )
        ).append('\n')
        for (s in snapshots) {
            sb.append(
                row(
                    Fmt.full(s.ts), s.ts, s.level, Fmt.n1(s.tempC), Fmt.n3(s.voltageV),
                    Fmt.n1(s.currentMa), Fmt.n2(s.powerW), Fmt.n1(s.capacityMah),
                    Fmt.n1(s.chargeCounterMah), if (s.charging) "1" else "0", s.chargeSource,
                    if (s.screenOn) "1" else "0", s.networkType, s.networkSignal,
                    s.networkOperator, s.signalLevel, s.sotMs, Fmt.n1(s.deepSleepPct),
                    Fmt.n2(s.dischargeRatePctH), s.topConsumer, Fmt.n1(s.topConsumerMah),
                    s.topWakelock, s.statsStartTs, s.source
                )
            ).append('\n')
        }
        sb.append('\n')
        sb.append(row("Потребители с последней зарядки")).append('\n')
        val totalMah = consumers.sumOf { it.mah }
        sb.append(
            row(
                "key", "name", "category", "uid", "mah", "share_pct", "bg_or_wakelock_ms",
                "bg_or_wakelock_human", "breakdown"
            )
        ).append('\n')
        for (c in consumers) {
            val share = if (totalMah > 0.0) c.mah / totalMah * 100.0 else 0.0
            sb.append(
                row(
                    c.key, c.name, Cat.label(c.category), c.uid, Fmt.n2(c.mah), Fmt.n1(share),
                    c.bgMs, Fmt.durShort(c.bgMs), c.breakdown
                )
            ).append('\n')
        }
        sb.append('\n')
        sb.append(row("Аномалии")).append('\n')
        sb.append(
            row(
                "ts_iso", "kind", "severity", "title", "detail", "current_ma", "temp_c",
                "level_pct", "network", "top_consumer", "top_wakelock"
            )
        ).append('\n')
        for (a in anomalies) {
            sb.append(
                row(
                    Fmt.full(a.ts), a.kind, a.severity, a.title, a.detail, Fmt.n1(a.currentMa),
                    Fmt.n1(a.tempC), a.level, a.network, a.topConsumer, a.topWakelock
                )
            ).append('\n')
        }
        return sb.toString()
    }

    // ------------------------------------------------------------ TXT

    private fun buildTxt(
        prefs: Prefs,
        sessionStart: Long,
        snapshots: List<SnapshotRow>,
        consumers: List<ConsumerAgg>,
        anomalies: List<AnomalyRow>,
        now: Long,
        latest: SnapshotRow?
    ): String {
        val sb = StringBuilder()
        sb.append("HYPER BATTERY MONITOR — ОТЧЁТ О СЕССИИ\n")
        sb.append("==================================================\n")
        sb.append("Сформировано: ${Fmt.full(now)}\n")
        if (sessionStart > 0L) sb.append("Начало сессии: ${Fmt.full(sessionStart)}\n")
        sb.append("Источник данных: ${if (prefs.lastSource == "base") "базовый уровень" else prefs.lastSource}\n")
        sb.append("Снимков в сессии: ${snapshots.size}\n")
        if (prefs.lastDumpError.isNotBlank() && prefs.lastSource == "base") {
            sb.append("Примечание: ${prefs.lastDumpError}\n")
        }
        sb.append('\n')

        if (latest != null) {
            sb.append("ТЕКУЩЕЕ СОСТОЯНИЕ (${Fmt.full(latest.ts)})\n")
            sb.append("--------------------------------------------------\n")
            sb.append("Заряд: ${latest.level}%")
            if (latest.charging) sb.append(" (зарядка: ${latest.chargeSource})")
            sb.append('\n')
            sb.append(
                "Ток: ${if (latest.currentMa > 0) Fmt.n1(latest.currentMa) + " мА" else "н/д"}" +
                    " · Мощность: ${Fmt.n2(latest.powerW)} Вт" +
                    " · Напряжение: ${Fmt.n3(latest.voltageV)} В\n"
            )
            sb.append(
                "Температура: ${Fmt.n1(latest.tempC)}°C" +
                    " · Расчётная ёмкость: ${Fmt.n1(latest.capacityMah)} мАч" +
                    " · Счётчик заряда: ${Fmt.n1(latest.chargeCounterMah)} мАч\n"
            )
            sb.append(
                "SoT с зарядки: ${Fmt.dur(latest.sotMs)}" +
                    " · Deep Sleep: ${Fmt.n1(latest.deepSleepPct)}%" +
                    " · Скорость: ${Fmt.n2(latest.dischargeRatePctH)} %/ч\n"
            )
            val net = buildString {
                append(latest.networkType)
                if (latest.networkOperator.isNotBlank()) append(", ").append(latest.networkOperator)
                if (latest.networkSignal.isNotBlank()) append(", ").append(latest.networkSignal)
            }
            sb.append("Сеть: $net · Экран: ${if (latest.screenOn) "вкл" else "выкл"}\n")
            sb.append("Главный потребитель: ${latest.topConsumer}")
            if (latest.topConsumerMah > 0.0) sb.append(" (${Fmt.n1(latest.topConsumerMah)} мАч)")
            sb.append('\n')
            sb.append("Главный wakelock: ${latest.topWakelock}\n")
            sb.append('\n')
        }

        sb.append("ПОТРЕБИТЕЛИ С ПОСЛЕДНЕЙ ЗАРЯДКИ\n")
        sb.append("--------------------------------------------------\n")
        val totalMah = consumers.sumOf { it.mah }
        if (consumers.isEmpty()) {
            sb.append("Нет данных. Для расширенного уровня нужны права DUMP (ADB) или Shizuku.\n")
        } else {
            sb.append(String.format("%-34s %9s %7s %11s  %s\n", "Потребитель", "мАч", "Доля", "Фон/WL", "Категория"))
            var i = 0
            for (c in consumers) {
                if (i++ >= 80) {
                    sb.append("… ещё ${consumers.size - i + 1} записей (см. CSV)\n")
                    break
                }
                val share = if (totalMah > 0.0) c.mah / totalMah * 100.0 else 0.0
                val name = if (c.name.length > 33) c.name.substring(0, 32) + "…" else c.name
                sb.append(
                    String.format(
                        "%-34s %9s %6s%% %11s  %s%s\n",
                        name, Fmt.n2(c.mah), Fmt.n1(share), Fmt.durShort(c.bgMs),
                        Cat.label(c.category),
                        if (c.breakdown.isNotBlank()) " · " + c.breakdown else ""
                    )
                )
            }
            sb.append("Итого: ${Fmt.n2(totalMah)} мАч\n")
        }
        sb.append('\n')

        sb.append("ЛОГ АНОМАЛИЙ (${anomalies.size})\n")
        sb.append("--------------------------------------------------\n")
        if (anomalies.isEmpty()) {
            sb.append("Аномалий не зафиксировано.\n")
        } else {
            for (a in anomalies) {
                val sev = when (a.severity) {
                    3 -> "!!!"
                    2 -> "!!"
                    else -> "!"
                }
                sb.append("${Fmt.full(a.ts)}  [$sev] ${a.title}\n")
                sb.append("  ${a.detail}\n")
                sb.append("  Заряд: ${a.level}%\n")
            }
        }
        sb.append('\n')

        sb.append("ДИНАМИКА (${snapshots.size} срезов)\n")
        sb.append("--------------------------------------------------\n")
        sb.append("Время            Заряд  Ток,мА  Вт    °C    %/ч   DeepSleep  SoT       Источник\n")
        for (s in snapshots) {
            sb.append(
                String.format(
                    "%-16s %5d  %6s  %4s  %4s  %5s  %8s%%  %-8s  %s\n",
                    Fmt.full(s.ts),
                    s.level,
                    if (s.currentMa > 0) Fmt.n1(s.currentMa) else "—",
                    Fmt.n2(s.powerW),
                    Fmt.n1(s.tempC),
                    Fmt.n2(s.dischargeRatePctH),
                    Fmt.n1(s.deepSleepPct),
                    Fmt.durShort(s.sotMs),
                    s.source
                )
            )
        }
        return sb.toString()
    }
}
