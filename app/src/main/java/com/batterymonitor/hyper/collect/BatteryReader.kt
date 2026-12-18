package com.batterymonitor.hyper.collect

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.telephony.TelephonyManager
import com.batterymonitor.hyper.Prefs
import com.batterymonitor.hyper.model.BatteryReading
import java.io.File
import kotlin.math.abs

/**
 * Base (unprivileged) telemetry: BatteryManager + sysfs fallback + Connectivity/Telephony.
 */
object BatteryReader {

    fun read(ctx: Context): BatteryReading {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()

        val sticky: Intent? = try {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            null
        }

        var level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level >= 0 && scale > 0 && scale != 100) {
            level = (level * 100.0 / scale).toInt()
        }
        if (level < 0) level = intProp(bm, BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)

        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val chargeSource = when (plugged) {
            1 -> "AC"
            2 -> "USB"
            3 -> "Беспроводная"
            4 -> "Док-станция"
            else -> if (status == BatteryManager.BATTERY_STATUS_FULL) "Полный заряд" else "Батарея"
        }

        var tempC = 0.0
        val tempRaw = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (tempRaw != Int.MIN_VALUE && tempRaw > -500 && tempRaw < 1500) {
            tempC = tempRaw / 10.0
        } else {
            val t = readSysLong("temp")
            if (t != null && t in 100..900) tempC = t / 10.0
        }

        var voltageV = 0.0
        val vMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        if (vMv > 0) voltageV = vMv / 1000.0
        if (voltageV <= 0.0) {
            readSysLong("voltage_now")?.let { raw ->
                voltageV = when {
                    raw > 100_000 -> raw / 1_000_000.0
                    raw > 1_000 -> raw / 1_000.0
                    else -> raw.toDouble()
                }
            }
        }

        // Current: BatteryManager returns microamps; negative or positive depending on OEM.
        var currentMa = 0.0
        var currentKnown = false
        val rawCurrent = intProp(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (rawCurrent != 0 && rawCurrent != Int.MIN_VALUE && rawCurrent != Int.MAX_VALUE) {
            val ma = normalizeCurrentFromApi(rawCurrent.toLong())
            if (ma > 0.0 && ma < 20_000.0) {
                currentMa = ma
                currentKnown = true
            }
        }
        if (!currentKnown) {
            val sys = readSysLong("current_now") ?: readSysLong("current_avg")
            if (sys != null && sys != 0L) {
                val ma = normalizeCurrentFromSysfs(sys)
                if (ma > 0.0 && ma < 20_000.0) {
                    currentMa = ma
                    currentKnown = true
                }
            }
        }

        // Charge counter (uAh) -> remaining mAh, and estimate real full capacity.
        var chargeCounterMah = 0.0
        val cc = intProp(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        if (cc > 0 && cc < 100_000) {
            chargeCounterMah = cc / 1000.0
        } else {
            readSysLong("charge_counter")?.let { raw ->
                if (raw > 0 && raw < 100_000_000) {
                    // Usually uAh on modern kernels.
                    val mah = if (raw > 100_000) raw / 1000.0 else raw.toDouble()
                    if (mah in 50.0..30_000.0) chargeCounterMah = mah
                }
            }
        }
        var capacityMah = 0.0
        if (chargeCounterMah > 0.0 && level > 0) {
            val est = chargeCounterMah * 100.0 / level
            if (est in 1500.0..12_000.0) capacityMah = est
        }
        if (capacityMah <= 0.0) {
            readSysLong("charge_full_design")?.let { raw ->
                val mah = if (raw > 100_000) raw / 1000.0 else raw.toDouble()
                if (mah in 1500.0..12_000.0) capacityMah = mah
            }
        }
        if (capacityMah <= 0.0) {
            val cached = prefs.lastCapacityMah
            if (cached in 1500.0..12_000.0) capacityMah = cached
        }
        if (capacityMah > 0.0) prefs.lastCapacityMah = capacityMah

        val powerW = if (currentKnown && voltageV > 0.0) currentMa * voltageV / 1000.0 else 0.0
        val screenOn = pm?.isInteractive ?: true

        // Network state.
        var networkType = "Нет сети"
        var wifi = false
        var cellular = false
        try {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val network = cm?.activeNetwork
            val caps: NetworkCapabilities? = if (network != null) cm?.getNetworkCapabilities(network) else null
            if (caps != null) {
                wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                val ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                networkType = when {
                    vpn && wifi -> "VPN (Wi-Fi)"
                    vpn && cellular -> "VPN (сотовая)"
                    wifi -> "Wi-Fi"
                    ethernet -> "Ethernet"
                    else -> "Сотовая сеть"
                }
            }
        } catch (t: Throwable) {
            // ignore
        }

        var operator = ""
        var signalLevel = -1
        var signalDbm: Int? = null
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        if (tm != null) {
            try {
                operator = tm.networkOperatorName ?: ""
            } catch (t: Throwable) {
                operator = ""
            }
            if (operator.isBlank()) {
                try {
                    operator = tm.simOperatorName ?: ""
                } catch (t: Throwable) {
                    operator = ""
                }
            }
            val hasPhonePerm = ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
            if (hasPhonePerm) {
                val tech = try {
                    tm.dataNetworkType
                } catch (t: Throwable) {
                    TelephonyManager.NETWORK_TYPE_UNKNOWN
                }
                val mobileLabel = when (tech) {
                    TelephonyManager.NETWORK_TYPE_NR -> "5G"
                    TelephonyManager.NETWORK_TYPE_LTE -> "4G"
                    TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
                    TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
                    TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_TD_SCDMA,
                    TelephonyManager.NETWORK_TYPE_EVDO_0, TelephonyManager.NETWORK_TYPE_EVDO_A,
                    TelephonyManager.NETWORK_TYPE_EVDO_B, TelephonyManager.NETWORK_TYPE_EHRPD -> "3G"
                    TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
                    TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_CDMA,
                    TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
                    TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi звонки"
                    else -> ""
                }
                if (!wifi && mobileLabel.isNotEmpty()) {
                    networkType = mobileLabel
                } else if (networkType == "Сотовая сеть" && mobileLabel.isNotEmpty()) {
                    networkType = mobileLabel
                }
                try {
                    val ss = tm.signalStrength
                    val cs = ss?.cellSignalStrengths?.firstOrNull()
                    if (cs != null) {
                        signalLevel = cs.level.coerceIn(0, 4)
                        val dbm = cs.dbm
                        if (dbm > -150 && dbm < 0) signalDbm = dbm
                    }
                } catch (t: Throwable) {
                    // signal unavailable without permission / modem redaction
                }
            } else if (!wifi && cellular) {
                networkType = "Сотовая сеть"
            }
        }

        return BatteryReading(
            ts = now,
            level = level.coerceIn(0, 100),
            tempC = tempC,
            voltageV = voltageV,
            currentMa = currentMa,
            powerW = powerW,
            capacityMah = capacityMah,
            chargeCounterMah = chargeCounterMah,
            charging = charging,
            chargeSource = chargeSource,
            screenOn = screenOn,
            networkType = networkType,
            networkOperator = operator,
            signalLevel = signalLevel,
            signalDbm = signalDbm,
            wifi = wifi,
            currentKnown = currentKnown
        )
    }

    private fun intProp(bm: BatteryManager?, prop: Int): Int {
        if (bm == null) return 0
        return try {
            bm.getIntProperty(prop)
        } catch (t: Throwable) {
            0
        }
    }

    // BatteryManager.BATTERY_PROPERTY_*_CURRENT is documented in microamperes.
    private fun normalizeCurrentFromApi(raw: Long): Double {
        return abs(raw) / 1000.0
    }

    // sysfs current_now/current_avg may be reported in µA or mA depending on kernel/OEM.
    // Large values are clearly µA. Small values (1..9999) are treated as mA to avoid
    // silently shrinking real 1..99 mA readings by 1000x.
    private fun normalizeCurrentFromSysfs(raw: Long): Double {
        val a = abs(raw)
        return when {
            a == 0L -> 0.0
            a >= 10_000 -> a / 1000.0 // microamps
            else -> a.toDouble() // milliamps
        }
    }

    private fun readSysLong(name: String): Long? {
        val paths = arrayOf(
            "/sys/class/power_supply/battery/$name",
            "/sys/class/power_supply/bms/$name"
        )
        for (p in paths) {
            try {
                val f = File(p)
                if (f.exists() && f.canRead()) {
                    val txt = f.readText().trim()
                    txt.toLongOrNull()?.let { return it }
                }
            } catch (t: Throwable) {
                // SELinux blocked or missing
            }
        }
        return null
    }
}
