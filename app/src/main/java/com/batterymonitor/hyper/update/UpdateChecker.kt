package com.batterymonitor.hyper.update

import com.batterymonitor.hyper.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Manual OTA update checker backed by GitHub Releases.
 * IMPORTANT: never invoked automatically — only from an explicit tap on
 * "Проверить обновление" in Settings, so the app spends zero battery on background checks.
 */
object UpdateChecker {

    private const val MAX_NOTES_CHARS = 4000
    private const val MAX_RESPONSE_CHARS = 2_000_000
    private val SHA256_REGEX = Regex("[0-9a-fA-F]{64}")

    /**
     * Blocking network call (GitHub API + optional .sha256 asset).
     * Must be invoked from a background thread.
     */
    fun check(): UpdateCheckResult {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
        return try {
            val json = httpGet(apiUrl, "application/vnd.github+json")
            parseRelease(json, BuildConfig.VERSION_NAME) { shaUrl ->
                try {
                    httpGet(shaUrl, "application/octet-stream")
                } catch (_: Throwable) {
                    null
                }
            }
        } catch (t: Throwable) {
            UpdateCheckResult(false, false, error = friendlyError(t))
        }
    }

    /** Parses the GitHub "latest release" JSON payload. Visible for unit tests. */
    fun parseRelease(
        json: String,
        currentVersion: String,
        shaFetcher: (String) -> String? = { null }
    ): UpdateCheckResult {
        val o = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return UpdateCheckResult(false, false, error = "Некорректный ответ GitHub")
        }
        if (o.optBoolean("draft", false)) {
            return UpdateCheckResult(false, false, error = "Последний релиз ещё не опубликован")
        }
        val tag = o.optString("tag_name", "").trim()
        val version = normalizeVersion(tag)
        if (version.isEmpty()) {
            return UpdateCheckResult(false, false, error = "В релизе GitHub не указана версия")
        }
        val htmlUrl = o.optString("html_url", "https://github.com/${BuildConfig.UPDATE_REPO}/releases")
        val notes = clipNotes(o.optString("body", "").trim())

        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        var shaAssetUrl: String? = null
        val apkAssets = ArrayList<JSONObject>()
        val assets = o.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                when {
                    name.endsWith(".apk", ignoreCase = true) -> apkAssets.add(a)
                    name.endsWith(".sha256", ignoreCase = true) && shaAssetUrl == null -> {
                        val u = a.optString("browser_download_url", "")
                        if (u.isNotEmpty()) shaAssetUrl = u
                    }
                }
            }
        }
        // Prefer the main HyperBatteryMonitor-*.apk asset when several APKs are attached.
        val apk = apkAssets.firstOrNull { it.optString("name").startsWith("HyperBatteryMonitor", ignoreCase = true) }
            ?: apkAssets.firstOrNull()
        if (apk != null) {
            apkUrl = apk.optString("browser_download_url", "")
            apkName = apk.optString("name", "")
            apkSize = apk.optLong("size", 0L)
        }
        if (apkUrl.isEmpty()) {
            return UpdateCheckResult(false, false, error = "В релизе $tag нет APK-файла")
        }

        var sha256: String? = null
        if (shaAssetUrl != null) {
            val text = shaFetcher(shaAssetUrl)
            if (text != null) {
                sha256 = SHA256_REGEX.find(text)?.value?.lowercase()
            }
        }

        val info = UpdateInfo(
            versionName = version,
            tag = tag,
            notes = notes,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSize = apkSize,
            sha256 = sha256,
            htmlUrl = htmlUrl
        )
        val hasUpdate = compareVersions(version, currentVersion) > 0
        return UpdateCheckResult(true, hasUpdate, info = info)
    }

    /** Compares dotted numeric versions ("1.0.10" > "1.0.2"). Non-numeric suffixes are ignored. */
    fun compareVersions(a: String, b: String): Int {
        val pa = parseVersionParts(a)
        val pb = parseVersionParts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    private fun parseVersionParts(v: String): List<Int> {
        val cleaned = normalizeVersion(v).substringBefore('-').substringBefore('+').substringBefore(' ')
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
    }

    private fun normalizeVersion(v: String): String = v.trim().removePrefix("v").removePrefix("V").trim()

    private fun clipNotes(raw: String): String {
        if (raw.length <= MAX_NOTES_CHARS) return raw
        return raw.substring(0, MAX_NOTES_CHARS).trimEnd() + "…"
    }

    private fun httpGet(url: String, accept: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "HyperBatteryMonitor/${BuildConfig.VERSION_NAME}")
        try {
            val code = conn.responseCode
            when {
                code == 404 -> throw IOException("Релизы на GitHub ещё не опубликованы")
                code == 403 || code == 429 -> throw IOException("GitHub временно ограничил запросы, повторите позже")
                code !in 200..299 -> throw IOException("GitHub ответил HTTP $code")
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (text.length > MAX_RESPONSE_CHARS) throw IOException("Слишком большой ответ GitHub")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(t: Throwable): String = when (t) {
        is UnknownHostException -> "Нет сети или GitHub недоступен"
        is SocketTimeoutException -> "Превышено время ожидания ответа GitHub"
        is IOException -> t.message?.takeIf { it.isNotBlank() } ?: "Сетевая ошибка"
        else -> "Ошибка проверки: ${t.message ?: t.javaClass.simpleName}"
    }
}
