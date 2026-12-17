package com.batterymonitor.hyper.collect

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import com.batterymonitor.hyper.shizuku.IShellService
import com.batterymonitor.hyper.shizuku.ShellUserService
import rikka.shizuku.Shizuku

/**
 * Thin wrapper around Shizuku: binds a UserService once and returns cached
 * dumpsys output chunk by chunk.
 */
object ShizukuShell {

    private var service: IShellService? = null
    private var binding = false
    private val lock = Object()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            synchronized(lock) {
                service = if (binder != null) IShellService.Stub.asInterface(binder) else null
                binding = false
                lock.notifyAll()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) {
                service = null
                binding = false
                lock.notifyAll()
            }
        }
    }

    fun binderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    private fun ensureBound(ctx: Context, timeoutMs: Long): IShellService? {
        synchronized(lock) {
            service?.let { return it }
            if (!hasPermission()) return null
            if (!binding) {
                binding = true
                try {
                    val component = ComponentName(ctx.packageName, ShellUserService::class.java.name)
                    val args = Shizuku.UserServiceArgs(component)
                        .daemon(false)
                        .processNameSuffix("shell")
                        .tag("hbm_shell")
                        .version(VERSION)
                        .debuggable(false)
                    Shizuku.bindUserService(args, connection)
                } catch (t: Throwable) {
                    binding = false
                    return null
                }
            }
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            while (service == null) {
                val left = deadline - SystemClock.uptimeMillis()
                if (left <= 0) break
                try {
                    lock.wait(left)
                } catch (e: InterruptedException) {
                    break
                }
            }
            if (service == null) binding = false
            return service
        }
    }

    /** Executes command through Shizuku; returns null on any failure. */
    fun exec(ctx: Context, command: String): String? {
        val svc = ensureBound(ctx.applicationContext, 7000L) ?: return null
        return try {
            val len = svc.run(command)
            if (len <= 0) return null
            val sb = StringBuilder(minOf(len, 4_000_000))
            var offset = 0
            while (offset < len) {
                val chunk = svc.read(offset, 100_000)
                if (chunk.isNullOrEmpty()) break
                sb.append(chunk)
                offset += chunk.length
            }
            sb.toString()
        } catch (t: Throwable) {
            synchronized(lock) {
                service = null
                binding = false
            }
            null
        }
    }

    private const val VERSION = 2
}
