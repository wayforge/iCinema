package com.icinema.pages.detail

import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.PlayableEpisode

enum class EpisodeDownloadState(val label: String) {
    AVAILABLE("未下载"), QUEUED("排队中"), DOWNLOADING("下载中"), DOWNLOADED("已下载")
}

internal fun episodeDownloadState(
    videoId: Long, sourceKey: String, episode: PlayableEpisode, tasks: List<DownloadTask>
): EpisodeDownloadState {
    val task = tasks.filter { it.videoId == videoId && it.sourceKey == sourceKey &&
        it.episodeIndex == episode.index && it.sourceUrl == episode.url }
        .maxByOrNull { it.updatedAt } ?: return EpisodeDownloadState.AVAILABLE
    return when {
        task.isFullyDownloaded -> EpisodeDownloadState.DOWNLOADED
        task.status == DownloadTask.STATUS_RUNNING -> EpisodeDownloadState.DOWNLOADING
        task.status == DownloadTask.STATUS_QUEUED -> EpisodeDownloadState.QUEUED
        else -> EpisodeDownloadState.AVAILABLE
    }
}
