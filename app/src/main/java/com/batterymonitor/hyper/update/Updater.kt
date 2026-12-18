package com.batterymonitor.hyper.update

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads, verifies and installs OTA APKs. Blocking methods must run off the main thread.
 * A downloaded APK is accepted only if:
 *  - its SHA-256 matches the release `.sha256` asset (when the asset exists);
 *  - package name and versionName match the published release;
 *  - it is signed with the exact same certificate as the installed app.
 */
object Updater {

    const val MIME_APK = "application/vnd.android.package-archive"
    const val UPDATES_DIR = "updates"
    private const val MAX_APK_BYTES = 120L * 1024 * 1024

    fun canInstallPackages(ctx: Context): Boolean = try {
        ctx.packageManager.canRequestPackageInstalls()
    } catch (_: Throwable) {
        false
    }

    /**
     * Downloads the release APK into cacheDir/updates, verifies it and returns the file.
     * Reuses an already verified file when present (e.g. after a cancelled install attempt).
     */
    fun downloadAndVerify(ctx: Context, info: UpdateInfo, onProgress: (Long, Long) -> Unit): File {
        val dir = File(ctx.cacheDir, UPDATES_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Не удалось создать папку для загрузки")
        val target = File(dir, "update-${safeName(info.versionName)}.apk")
        dir.listFiles()?.forEach { f ->
            if (f.name != target.name) {
                try {
                    f.delete()
                } catch (_: Throwable) {
                }
            }
        }
        if (target.isFile && target.length() > 0L) {
            try {
                verify(ctx, target, info)
                onProgress(target.length(), target.length())
                return target
            } catch (_: Throwable) {
                target.delete()
            }
        }

        val tmp = File(dir, target.name + ".part")
        if (tmp.exists()) tmp.delete()
        val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "application/octet-stream")
        conn.setRequestProperty("User-Agent", "HyperBatteryMonitor/${com.batterymonitor.hyper.BuildConfig.VERSION_NAME}")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code при загрузке APK")
            val total = if (info.apkSize > 0L) info.apkSize else conn.contentLengthLong
            if (total > MAX_APK_BYTES) throw IOException("APK слишком большой")
            var lastPct = -1
            var lastPost = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK_BYTES) throw IOException("APK слишком большой")
                        out.write(buf, 0, n)
                        val pct = if (total > 0L) ((done * 100L) / total).toInt() else -1
                        val now = SystemClock.elapsedRealtime()
                        if (pct != lastPct && (now - lastPost >= 120L || pct == 100)) {
                            lastPct = pct
                            lastPost = now
                            onProgress(done, total)
                        }
                    }
                    out.flush()
                    try {
                        out.fd.sync()
                    } catch (_: Throwable) {
                    }
                }
            }
            if (tmp.length() <= 0L) throw IOException("Загруженный файл пуст")
            if (info.apkSize > 0L && tmp.length() != info.apkSize) {
                throw IOException("Размер загруженного файла не совпадает (${tmp.length()} из ${info.apkSize})")
            }
            verify(ctx, tmp, info)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            onProgress(target.length(), target.length())
            return target
        } catch (t: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    /** Opens the system package installer for a verified APK served by UpdateFileProvider. */
    fun launchInstaller(ctx: Context, file: File): Boolean {
        return try {
            val uri = UpdateFileProvider.uriFor(ctx, file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, MIME_APK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.clipData = ClipData.newRawUri("apk", uri)
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun verify(ctx: Context, file: File, info: UpdateInfo) {
        if (!file.isFile || file.length() <= 0L) throw IOException("Файл обновления пуст")
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val legacySignatures = PackageManager.GET_SIGNATURES
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or legacySignatures
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException("Файл повреждён или не является APK")
        if (archive.packageName != ctx.packageName) throw IOException("APK относится к другому приложению")
        val archiveVersion = archive.versionName?.let { normalizeVersion(it) }.orEmpty()
        val expectedVersion = normalizeVersion(info.versionName)
        if (archiveVersion.isNotEmpty() && expectedVersion.isNotEmpty() && archiveVersion != expectedVersion) {
            throw IOException("Версия в APK ($archiveVersion) не совпадает с релизом ($expectedVersion)")
        }

        val current = pm.getPackageInfo(ctx.packageName, 0)
        val currentVc = current.longVersionCode
        val archiveVc = archive.longVersionCode
        if (archiveVc > 0L && currentVc > 0L && archiveVc <= currentVc) {
            throw IOException("APK не новее установленной версии (versionCode $archiveVc <= $currentVc)")
        }
        val expectedHash = info.sha256?.trim()?.lowercase().orEmpty()
        if (expectedHash.isNotEmpty()) {
            val actual = sha256OfFile(file)
            if (actual != expectedHash) throw IOException("Контрольная сумма SHA-256 не совпадает — файл повреждён")
        }
        val self = pm.getPackageInfo(ctx.packageName, flags)
        val selfCerts = certHashes(self)
        val newCerts = certHashes(archive)
        if (selfCerts.isEmpty() || newCerts.isEmpty()) throw IOException("Не удалось проверить цифровую подпись APK")
        if (selfCerts != newCerts) throw IOException("Подпись APK не совпадает с установленным приложением")
    }

    private fun certHashes(info: PackageInfo?): Set<String> {
        val out = HashSet<String>()
        val si = info?.signingInfo
        if (si != null) {
            try {
                si.apkContentsSigners?.forEach { out.add(sha256Bytes(it.toByteArray())) }
            } catch (_: Throwable) {
            }
        }
        if (out.isEmpty()) {
            try {
                @Suppress("DEPRECATION")
                info?.signatures?.forEach { out.add(sha256Bytes(it.toByteArray())) }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    private fun sha256OfFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(java.util.Locale.US, it) }
    }

    private fun sha256Bytes(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(data).joinToString("") { "%02x".format(java.util.Locale.US, it) }
    }

    private fun normalizeVersion(v: String): String = v.trim().removePrefix("v").removePrefix("V").trim()

    private fun safeName(v: String): String = v.replace(Regex("[^0-9A-Za-z._-]"), "_")
}
