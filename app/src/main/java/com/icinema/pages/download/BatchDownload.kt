package com.icinema.pages.download

data class EpisodeDownloadRequest(
    val videoId: Long,
    val videoName: String,
    val episodeTitle: String,
    val episodeIndex: Int,
    val sourceKey: String,
    val sourceUrl: String
)

data class BatchDownloadResult(val added: Int, val skipped: Int, val failed: Int)
