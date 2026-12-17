package com.batterymonitor.hyper.collect

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import java.util.concurrent.TimeUnit

data class DumpStatus(
    val directDump: Boolean,
    val shizukuInstalled: Boolean,
    val shizukuBinder: Boolean,
    val shizukuPermission: Boolean
) {
    val shizukuReady: Boolean get() = shizukuBinder && shizukuPermission
    val extendedAvailable: Boolean get() = directDump || shizukuReady

    val label: String
        get() = when {
            directDump -> "DUMP через ADB"
            shizukuReady -> "Shizuku"
            shizukuBinder -> "Shizuku: нет разрешения"
            shizukuInstalled -> "Shizuku не запущен"
            else -> "только базовый уровень"
        }
}

data class ExecResult(val text: String, val source: String)

object DumpExecutor {

    private const val MAX_CHARS = 12_000_000
    private const val TIMEOUT_SEC = 25L

    fun status(ctx: Context): DumpStatus {
        val direct = ctx.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
        val installed = try {
            ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (t: Throwable) {
            false
        }
        val binder = ShizukuShell.binderAlive()
        val permission = binder && ShizukuShell.hasPermission()
        return DumpStatus(direct, installed, binder, permission)
    }

    /** Runs a dumpsys command: direct exec with DUMP permission first, then Shizuku. */
    fun run(ctx: Context, command: String): ExecResult? {
        val app = ctx.applicationContext
        if (app.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED) {
            val out = directExec(command)
            if (isValid(out)) return ExecResult(out!!, "DUMP")
        }
        if (ShizukuShell.hasPermission()) {
            val out = ShizukuShell.exec(app, command)
            if (isValid(out)) return ExecResult(out!!, "Shizuku")
        }
        return null
    }

    private fun isValid(out: String?): Boolean {
        if (out.isNullOrBlank()) return false
        if (out.startsWith("ERROR:") || out.startsWith("TIMEOUT:")) return false
        if (out.contains("Permission Denial") || out.contains("requires android.permission.DUMP")) return false
        return true
    }

    private fun directExec(command: String): String? {
        return try {
            val proc = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val out = StringBuilder()
            val reader = Thread {
                try {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                        val buf = CharArray(16_384)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            out.append(buf, 0, n)
                            if (out.length > MAX_CHARS) break
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            reader.isDaemon = true
            reader.start()
            val finished = proc.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                reader.join(1000)
                return null
            }
            reader.join(3000)
            out.toString()
        } catch (t: Throwable) {
            null
        }
    }
}
