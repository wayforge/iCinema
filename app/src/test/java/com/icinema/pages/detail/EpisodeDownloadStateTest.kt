package com.icinema.pages.detail

import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.PlayableEpisode
import org.junit.Assert.*
import org.junit.Test

class EpisodeDownloadStateTest {
    private val episode = PlayableEpisode(3, "第4集", "https://example.test/4.m3u8?token=one", true)
    private fun task(status: String = DownloadTask.STATUS_COMPLETED, progress: Int = 100) = DownloadTask(
        1, 42, "测试剧", "第4集", 3, "line-a", episode.url, progress, status, 2, 2, 0, 0, null, 1, 1)

    @Test fun onlyCompleteMatchingResourceGetsDownloadedState() {
        assertEquals(EpisodeDownloadState.DOWNLOADED, episodeDownloadState(42, "line-a", episode, listOf(task())))
        assertEquals(EpisodeDownloadState.AVAILABLE, episodeDownloadState(42, "line-a", episode, listOf(task(progress = 99))))
        assertEquals(EpisodeDownloadState.AVAILABLE, episodeDownloadState(42, "line-a", episode,
            listOf(task(DownloadTask.STATUS_NEEDS_REPAIR))))
    }

    @Test fun otherMovieLineEpisodeAndChangedQueryCannotMarkDownloaded() {
        for (other in listOf(task().copy(videoId = 9), task().copy(sourceKey = "line-b"),
            task().copy(episodeIndex = 4), task().copy(sourceUrl = episode.url.replace("one", "two")))) {
            assertEquals(EpisodeDownloadState.AVAILABLE, episodeDownloadState(42, "line-a", episode, listOf(other)))
        }
    }

    @Test fun activeJobsCannotBeSelectedButPausedAndFailedCanRetry() {
        for ((status, expected) in listOf(DownloadTask.STATUS_RUNNING to EpisodeDownloadState.DOWNLOADING,
            DownloadTask.STATUS_QUEUED to EpisodeDownloadState.QUEUED,
            DownloadTask.STATUS_PAUSED to EpisodeDownloadState.AVAILABLE,
            DownloadTask.STATUS_FAILED to EpisodeDownloadState.AVAILABLE,
            DownloadTask.STATUS_CANCELLED to EpisodeDownloadState.AVAILABLE)) {
            assertEquals(expected, episodeDownloadState(42, "line-a", episode, listOf(task(status, 20))))
        }
        assertEquals(EpisodeDownloadState.AVAILABLE, episodeDownloadState(42, "line-a", episode, emptyList()))
    }

    @Test fun clearingVideoForRecreationPreservesTheLiveDownloadSnapshotAndSubmission() {
        val current = DetailContract.UiState(currentVideoId = 42, downloadTasks = listOf(task()), isBatchSubmitting = true)
        val cleared = DetailReducer().reduce(current, DetailContract.Mutation.VideoCleared)
        assertNull(cleared.currentVideoId)
        assertEquals(listOf(task()), cleared.downloadTasks)
        assertTrue(cleared.isBatchSubmitting)
    }
}
