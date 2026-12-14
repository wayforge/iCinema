package com.icinema.domain.model

data class DownloadTask(
    val id: Long,
    val videoId: Long,
    val videoName: String,
    val episodeTitle: String,
    val episodeIndex: Int,
    val sourceKey: String,
    val sourceUrl: String,
    val progress: Int,
    val status: String,
    val totalSegments: Int,
    val cachedSegments: Int,
    /** Segments classified as ads (URL/fingerprint). */
    val adSegmentsDetected: Int,
    /** Ad segment files removed from local cache after classify. */
    val adSegmentsRemoved: Int,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long
) {
    val contentSegments: Int
        get() = (totalSegments - adSegmentsDetected).coerceAtLeast(0)

    val isTerminal: Boolean
        get() = status == STATUS_COMPLETED || needsRepair || status == STATUS_FAILED || status == STATUS_CANCELLED

    val needsRepair: Boolean
        get() = status == STATUS_NEEDS_REPAIR

    val isFullyDownloaded: Boolean
        get() = status == STATUS_COMPLETED && progress == 100

    val canPause: Boolean
        get() = status == STATUS_RUNNING || status == STATUS_QUEUED

    val canResume: Boolean
        get() = status == STATUS_PAUSED ||
            status == STATUS_CANCELLED ||
            status == STATUS_FAILED ||
            needsRepair ||
            (status == STATUS_COMPLETED && progress < 100)

    val canPlay: Boolean
        get() = !needsRepair && videoId > 0L && sourceUrl.isNotBlank() &&
            (progress > 0 || status == STATUS_COMPLETED || status == STATUS_RUNNING || status == STATUS_PAUSED)

    val statusLabel: String
        get() = when (status) {
            STATUS_QUEUED -> "排队中"
            STATUS_RUNNING -> "下载中"
            STATUS_PAUSED -> "已暂停"
            STATUS_COMPLETED -> "已完成"
            STATUS_NEEDS_REPAIR -> "待恢复离线播放"
            STATUS_FAILED -> "失败"
            STATUS_CANCELLED -> "已取消"
            else -> status
        }

    companion object {
        const val STATUS_QUEUED = "queued"
        const val STATUS_RUNNING = "running"
        const val STATUS_PAUSED = "paused"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_NEEDS_REPAIR = "needs_repair"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELLED = "cancelled"
    }
}
