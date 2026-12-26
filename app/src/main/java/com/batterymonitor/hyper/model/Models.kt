package com.batterymonitor.hyper.model

object Cat {
    const val HARDWARE = "hardware"
    const val SYSTEM = "system"
    const val APP = "app"
    const val WAKELOCK = "wakelock"
    const val KERNEL_WL = "kernel_wl"

    fun label(cat: String?): String = when (cat) {
        HARDWARE -> "Железо"
        SYSTEM -> "Система"
        APP -> "Приложение"
        WAKELOCK -> "Wakelock"
        KERNEL_WL -> "Kernel WL"
        else -> "Прочее"
    }
}

enum class Period(val label: String) {
    SINCE_CHARGE("С зарядки"),
    DAY("24 часа"),
    HOUR("1 час"),
    ALL_TIME("За всё время")
}

enum class SortMode(val label: String) {
    MAH_DESC("мАч ↓"),
    MAH_ASC("мАч ↑"),
    BG_DESC("Фон ↓"),
    NAME("Имя А-Я")
}

data class BatteryReading(
    val ts: Long = System.currentTimeMillis(),
    val level: Int = 0,
    val tempC: Double = 0.0,
    val voltageV: Double = 0.0,
    val currentMa: Double = 0.0,
    val powerW: Double = 0.0,
    val capacityMah: Double = 0.0,
    val chargeCounterMah: Double = 0.0,
    val charging: Boolean = false,
    val chargeSource: String = "—",
    val screenOn: Boolean = true,
    val networkType: String = "—",
    val networkOperator: String = "",
    val signalLevel: Int = -1,
    val signalDbm: Int? = null,
    val wifi: Boolean = false,
    val currentKnown: Boolean = false
)

data class ComponentEstimate(
    val id: String,
    val rawLabel: String,
    val deviceMah: Double,
    val appsMah: Double,
    val durationMs: Long
)

data class UidEstimate(
    val uid: Int,
    val rawUid: String,
    val totalMah: Double,
    val fgMah: Double,
    val bgMah: Double,
    val fgsMah: Double,
    val cachedMah: Double,
    val components: Map<String, Double>
)

data class WakeLockEstimate(
    val uid: Int,
    val rawUid: String,
    val name: String,
    val durationMs: Long,
    val count: Int,
    val kernel: Boolean
)

data class ActiveWakeLock(
    val name: String,
    val uid: Int,
    val type: String
)

data class PowerInfo(
    val wakefulness: String = "",
    val displayState: String = "",
    val activeWakeLocks: List<ActiveWakeLock> = emptyList(),
    val suspendBlockers: List<String> = emptyList()
)

data class BatteryStatsDump(
    val capacityMah: Double? = null,
    val computedDrainMah: Double? = null,
    val actualDrainMah: Double? = null,
    val dischargeMah: Double? = null,
    val statsStartTs: Long? = null,
    val timeOnBatteryMs: Long = 0L,
    val realtimeOnBatteryMs: Long = 0L,
    val uptimeOnBatteryMs: Long = 0L,
    val deepSleepPct: Double? = null,
    val screenOnMs: Long = 0L,
    val screenOffMs: Long = 0L,
    val components: List<ComponentEstimate> = emptyList(),
    val uids: List<UidEstimate> = emptyList(),
    val partialWakeLocks: List<WakeLockEstimate> = emptyList(),
    val kernelWakeLocks: List<WakeLockEstimate> = emptyList(),
    val wakeupReasons: List<WakeLockEstimate> = emptyList(),
    val hasEstimatedPower: Boolean = false
) {
    val valid: Boolean
        get() = hasEstimatedPower || uids.isNotEmpty() || components.isNotEmpty() ||
            realtimeOnBatteryMs > 0 || statsStartTs != null
}

data class ResolvedUid(
    val uid: Int,
    val name: String,
    val category: String,
    val group: String,
    val packageName: String?
)

data class SnapshotRow(
    val id: Long = 0,
    val ts: Long,
    val level: Int,
    val tempC: Double,
    val voltageV: Double,
    val currentMa: Double,
    val powerW: Double,
    val capacityMah: Double,
    val chargeCounterMah: Double,
    val charging: Boolean,
    val chargeSource: String,
    val screenOn: Boolean,
    val networkType: String,
    val networkSignal: String,
    val networkOperator: String,
    val signalLevel: Int,
    val sotMs: Long,
    val deepSleepPct: Double,
    val dischargeRatePctH: Double,
    val topConsumer: String,
    val topConsumerMah: Double,
    val topWakelock: String,
    val statsStartTs: Long,
    val source: String
)

data class ConsumerDelta(
    val key: String,
    val name: String,
    val category: String,
    val uid: Int,
    val mah: Double,
    val bgMs: Long,
    val breakdown: String
)

data class ConsumerAgg(
    val key: String,
    val name: String,
    val category: String,
    val uid: Int,
    val mah: Double,
    val bgMs: Long,
    val breakdown: String
)

data class AnomalyRow(
    val id: Long = 0,
    val ts: Long,
    val kind: String,
    val severity: Int,
    val title: String,
    val detail: String,
    val currentMa: Double,
    val tempC: Double,
    val level: Int,
    val network: String,
    val topConsumer: String,
    val topWakelock: String
)

data class CumItem(
    val key: String,
    val name: String,
    val category: String,
    val uid: Int,
    val mahCum: Double,
    val durCumMs: Long,
    val breakdown: String = ""
)
