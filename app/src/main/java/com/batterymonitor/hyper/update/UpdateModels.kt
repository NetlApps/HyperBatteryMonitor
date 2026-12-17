package com.batterymonitor.hyper.update

/** Parsed GitHub Release that contains an APK asset. */
data class UpdateInfo(
    val versionName: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val sha256: String?,
    val htmlUrl: String
)

data class UpdateCheckResult(
    val ok: Boolean,
    val hasUpdate: Boolean,
    val info: UpdateInfo? = null,
    val error: String? = null
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    NEED_PERMISSION,
    ERROR
}

/** UI state of the manual update card in Settings. */
data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val info: UpdateInfo? = null,
    val progressPct: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val message: String = ""
)
