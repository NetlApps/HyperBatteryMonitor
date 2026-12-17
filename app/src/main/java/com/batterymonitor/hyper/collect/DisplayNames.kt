package com.batterymonitor.hyper.collect

import com.batterymonitor.hyper.model.Cat
import java.util.Locale

data class ComponentMeta(val id: String, val name: String, val category: String)

/** Maps AOSP power-component identifiers and wake lock names to compact Russian labels. */
object DisplayNames {

    fun normalizeComponentId(raw: String): String {
        val s = raw.trim().lowercase(Locale.US)
            .replace(' ', '_')
            .replace('-', '_')
            .replace("(", "_").replace(")", "")
        return when (s) {
            "cell", "mobile", "mobile_network", "cell_radio", "mobile_data" -> "mobile_radio"
            "gps" -> "gnss"
            "idle_mode" -> "idle"
            "wi_fi", "wifi_radio" -> "wifi"
            "flash_light" -> "flashlight"
            "bluetooth_radio" -> "bluetooth"
            "ambient" -> "ambient_display"
            "system" -> "system_services"
            else -> s
        }
    }

    fun componentMeta(id: String): ComponentMeta = when (id) {
        "screen" -> ComponentMeta(id, "Экран и подсветка", Cat.HARDWARE)
        "cpu" -> ComponentMeta(id, "Процессор (CPU)", Cat.HARDWARE)
        "mobile_radio" -> ComponentMeta(id, "Модем / сотовая сеть", Cat.HARDWARE)
        "wifi" -> ComponentMeta(id, "Wi-Fi", Cat.HARDWARE)
        "bluetooth" -> ComponentMeta(id, "Bluetooth", Cat.HARDWARE)
        "gnss" -> ComponentMeta(id, "GPS / GNSS", Cat.HARDWARE)
        "audio" -> ComponentMeta(id, "Аудио", Cat.HARDWARE)
        "camera" -> ComponentMeta(id, "Камера", Cat.HARDWARE)
        "flashlight" -> ComponentMeta(id, "Фонарик", Cat.HARDWARE)
        "video" -> ComponentMeta(id, "Видео", Cat.HARDWARE)
        "sensors" -> ComponentMeta(id, "Датчики", Cat.HARDWARE)
        "phone" -> ComponentMeta(id, "Телефония / радиомодуль", Cat.HARDWARE)
        "idle" -> ComponentMeta(id, "Ожидание (Idle)", Cat.HARDWARE)
        "ambient_display" -> ComponentMeta(id, "Always-on дисплей", Cat.HARDWARE)
        "memory" -> ComponentMeta(id, "Память", Cat.SYSTEM)
        "system_services" -> ComponentMeta(id, "Системные службы Android", Cat.SYSTEM)
        "wakelock" -> ComponentMeta(id, "Блокировки пробуждения (Wakelock)", Cat.WAKELOCK)
        "reattributed" -> ComponentMeta(id, "Перераспределено", Cat.SYSTEM)
        else -> ComponentMeta(
            id,
            id.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.getDefault()) },
            Cat.HARDWARE
        )
    }

    fun componentShort(id: String): String = when (id) {
        "cpu" -> "CPU"
        "screen" -> "экран"
        "mobile_radio" -> "модем"
        "wifi" -> "Wi-Fi"
        "bluetooth" -> "BT"
        "gnss" -> "GPS"
        "audio" -> "аудио"
        "camera" -> "камера"
        "flashlight" -> "фонарик"
        "video" -> "видео"
        "sensors" -> "датчики"
        "phone" -> "телефон"
        "idle" -> "idle"
        "memory" -> "память"
        "system_services" -> "система"
        "wakelock" -> "wakelock"
        "ambient_display" -> "AOD"
        else -> id
    }

    /** Pretty name for a wake lock; keeps package/job info which is useful for diagnostics. */
    fun friendlyWakelock(raw: String): String {
        val s = raw.trim()
        val out = when {
            s.startsWith("*job*/") -> "Job: " + s.removePrefix("*job*/")
            s.startsWith("*alarm*/") -> "Alarm: " + s.removePrefix("*alarm*/")
            s.startsWith("*vibrator*") -> "Vibrator"
            s == "*sync*/com.google.android.gms" -> "GMS sync"
            s.isBlank() -> "—"
            else -> s
        }
        return if (out.length > 90) out.substring(0, 87) + "…" else out
    }
}
