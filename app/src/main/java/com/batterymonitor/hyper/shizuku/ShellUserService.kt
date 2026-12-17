package com.batterymonitor.hyper.shizuku

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's process with shell (adb) or root identity.
 * Output is cached here and pulled by the app in small chunks, because
 * `dumpsys batterystats` often exceeds the Binder transaction limit.
 */
class ShellUserService : IShellService.Stub() {

    @Volatile
    private var output: String = ""

    private val lock = Any()

    override fun run(command: String): Int {
        synchronized(lock) {
            return try {
                val proc = ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true)
                    .start()
                val reader = Executors.newSingleThreadExecutor()
                val future = reader.submit<String> {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
                val text: String = try {
                    future.get(25, TimeUnit.SECONDS)
                } catch (te: TimeoutException) {
                    proc.destroyForcibly()
                    future.cancel(true)
                    "TIMEOUT: $command"
                } catch (t: Throwable) {
                    proc.destroyForcibly()
                    "ERROR: ${t.message}"
                }
                reader.shutdownNow()
                try {
                    proc.waitFor(2, TimeUnit.SECONDS)
                } catch (_: Throwable) {
                }
                output = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
                output.length
            } catch (t: Throwable) {
                output = "ERROR: ${t.message}"
                -1
            }
        }
    }

    override fun read(offset: Int, length: Int): String {
        synchronized(lock) {
            val s = output
            if (offset < 0 || offset >= s.length || length <= 0) return ""
            val len = length.coerceAtMost(MAX_CHUNK)
            val end = minOf(s.length, offset + len)
            return s.substring(offset, end)
        }
    }

    override fun destroy() {
        exitProcess(0)
    }

    companion object {
        private const val MAX_CHARS = 12_000_000
        private const val MAX_CHUNK = 150_000
    }
}
