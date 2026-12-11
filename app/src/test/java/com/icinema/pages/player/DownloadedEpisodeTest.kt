package com.icinema.pages.player

import com.icinema.domain.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadedEpisodeTest {
    @Test
    fun usesExactSavedUrlAndEpisodeIndexRatherThanRebuildingThePlaylist() {
        val saved = task.toPlayableEpisode()
        assertEquals(14, saved?.index)
        assertEquals("第15集", saved?.title)
        assertEquals("https://example.test/saved.m3u8?token=old", saved?.url)
    }

    @Test
    fun legacyTaskWithoutAPlayableUrlCannotStartPlayback() {
        assertNull(task.copy(sourceUrl = "").toPlayableEpisode())
    }

    private val task = DownloadTask(
        id = 2, videoId = 42, videoName = "影片", episodeTitle = "第15集", episodeIndex = 14,
        sourceKey = "线路", sourceUrl = "https://example.test/saved.m3u8?token=old", progress = 100,
        status = DownloadTask.STATUS_COMPLETED, totalSegments = 3, cachedSegments = 3,
        adSegmentsDetected = 0, adSegmentsRemoved = 0, errorMessage = null, createdAt = 1, updatedAt = 2
    )
}
