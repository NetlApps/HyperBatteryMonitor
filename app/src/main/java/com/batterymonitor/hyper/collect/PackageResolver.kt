package com.batterymonitor.hyper.collect

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.batterymonitor.hyper.model.Cat
import com.batterymonitor.hyper.model.ResolvedUid
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves Android UIDs / package names into human-readable names and categories
 * (Android system, Google services, HyperOS system processes, third-party apps).
 */
object PackageResolver {

    private val uidCache = ConcurrentHashMap<Int, ResolvedUid>()
    private val pkgCache = ConcurrentHashMap<String, ResolvedUid>()

    fun resolveUid(ctx: Context, uid: Int): ResolvedUid {
        uidCache[uid]?.let { return it }
        val r = resolveUidInternal(ctx.applicationContext, uid)
        uidCache[uid] = r
        return r
    }

    fun resolvePackage(ctx: Context, pkg: String): ResolvedUid {
        pkgCache[pkg]?.let { return it }
        val r = resolvePackageInternal(ctx.applicationContext, pkg, null)
        pkgCache[pkg] = r
        return r
    }

    private fun resolveUidInternal(ctx: Context, uid: Int): ResolvedUid {
        specialName(uid)?.let { name ->
            return ResolvedUid(uid, name, Cat.SYSTEM, "Android", null)
        }
        val pm = ctx.packageManager
        val pkgs: Array<String>? = try {
            pm.getPackagesForUid(uid)
        } catch (t: Throwable) {
            null
        }
        if (pkgs.isNullOrEmpty()) {
            return if (uid < 10000) {
                ResolvedUid(uid, "Системный UID $uid", Cat.SYSTEM, "Android", null)
            } else {
                ResolvedUid(uid, "UID $uid", Cat.APP, "Приложения", null)
            }
        }
        val sorted = pkgs.sorted()
        val main = when {
            sorted.any { it == "com.google.android.gms" } -> "com.google.android.gms"
            sorted.any { it == "com.google.android.gsf" } -> "com.google.android.gsf"
            else -> sorted.first()
        }
        return resolvePackageInternal(ctx, main, uid)
    }

    private fun resolvePackageInternal(ctx: Context, pkg: String, uidHint: Int?): ResolvedUid {
        val pm = ctx.packageManager
        var label = pkg
        var ai: ApplicationInfo? = null
        try {
            ai = pm.getApplicationInfo(pkg, 0)
            label = pm.getApplicationLabel(ai).toString().ifBlank { pkg }
        } catch (t: Throwable) {
            // package may have been uninstalled or hidden
        }
        val uid = uidHint ?: ai?.uid ?: -1
        val group = when {
            pkg == "android" -> "Android"
            pkg.startsWith("com.google.") || pkg == "com.android.vending" || pkg == "com.android.gsf" ->
                "Google"
            pkg.startsWith("com.miui.") || pkg.startsWith("com.xiaomi.") ||
                pkg.startsWith("miui.") || pkg.startsWith("com.mi.") -> "HyperOS"
            else -> null
        }
        val isSystem = ai != null && (ai.flags and (
            ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            )) != 0
        val category = if (uid in 1..9999 || isSystem || pkg == "android") Cat.SYSTEM else Cat.APP
        val finalGroup = group ?: if (category == Cat.SYSTEM) "Android" else "Приложения"
        val display = if (pkg == "android") "Система Android" else label
        return ResolvedUid(uid, display, category, finalGroup, pkg)
    }

    private fun specialName(uid: Int): String? = when (uid) {
        0 -> "Ядро Android (root)"
        1000 -> "Система Android"
        1001 -> "Телефония"
        1002 -> "Bluetooth"
        1010 -> "Служба Wi-Fi"
        1013 -> "Медиа-сервер"
        1027 -> "NFC"
        1041 -> "Аудиосервер"
        1073 -> "Сетевой стек"
        else -> null
    }
}
