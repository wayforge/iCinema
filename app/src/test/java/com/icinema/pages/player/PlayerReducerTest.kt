package com.icinema.pages.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerReducerTest {
    private val reducer = PlayerReducer()

    @Test fun `marker editing exposes controls and selection clears editing duration`() {
        val markers = com.icinema.domain.model.PlaybackMarkers(introEndMs = 90_000L)
        var state = reducer.reduce(PlayerContract.UiState(controlsVisible = false), PlayerContract.Mutation.MarkersChanged(markers))
        state = reducer.reduce(state, PlayerContract.Mutation.MarkerEditingChanged(true, 2_700_000L))
        state = reducer.reduce(state, PlayerContract.Mutation.MarkerSavingChanged(true))
        assertEquals(markers, state.playbackMarkers)
        assertEquals(true, state.markerEditing)
        assertEquals(true, state.controlsVisible)
        val episode = com.icinema.domain.model.PlayableEpisode(1, "第2集", "https://example.test/2.m3u8", true)
        state = reducer.reduce(state, PlayerContract.Mutation.EpisodeSelected(1, episode, true))
        assertEquals(false, state.markerEditing)
        assertEquals(false, state.markerSaving)
        assertEquals(0L, state.markerDurationMs)
    }

    @Test fun `loading a different source clears the previous markers and editing session`() {
        val state = reducer.reduce(PlayerContract.UiState(
            playbackMarkers = com.icinema.domain.model.PlaybackMarkers(introEndMs = 90_000L),
            markerEditing = true
        ), PlayerContract.Mutation.LoadStarted(2L, "other", 0))
        assertEquals(com.icinema.domain.model.PlaybackMarkers(), state.playbackMarkers)
        assertEquals(false, state.markerEditing)
        assertEquals(false, state.toChromeUi().markerEditing)
    }

    @Test
    fun `next episode availability uses original identity rather than filtered count`() {
        val first = com.icinema.domain.model.PlayableEpisode(2, "第3集", "https://example.test/3.m3u8", true)
        val last = com.icinema.domain.model.PlayableEpisode(5, "第6集", "https://example.test/6.m3u8", true)
        val video = com.icinema.domain.model.Video(1, "测试", "", null, null, null,
            null, null, null, null, null, null, null, null)
        val state = reducer.reduce(PlayerContract.UiState(), PlayerContract.Mutation.LoadSucceeded(
            videoId = 1, video = video,
            playSources = listOf(com.icinema.domain.model.PlaySource("hls", listOf(first, last))),
            sourceKey = "hls", episodeIndex = 2, currentEpisode = first, resumePositionMs = null
        ))
        assertEquals(true, state.canPlayNext)
    }

    @Test
    fun `stores error detail and clears it with the next error reset`() {
        val failed = reducer.reduce(
            PlayerContract.UiState(),
            PlayerContract.Mutation.ErrorChanged(
                message = "当前线路播放失败",
                detail = "PlaybackException: response code 503"
            )
        )

        assertEquals("当前线路播放失败", failed.error)
        assertEquals("PlaybackException: response code 503", failed.errorDetail)

        val reset = reducer.reduce(failed, PlayerContract.Mutation.ErrorChanged(null))

        assertNull(reset.error)
        assertNull(reset.errorDetail)
    }

    @Test
    fun `keeps incomplete local download repair prompt across generic error resets`() {
        val repair = reducer.reduce(
            PlayerContract.UiState(),
            PlayerContract.Mutation.DownloadRepairChanged(PlayerContract.DownloadRepair.Needed)
        )
        assertEquals(true, repair.downloadNeedsRepair)

        val generic = reducer.reduce(repair, PlayerContract.Mutation.ErrorChanged("网络错误"))
        assertEquals(true, generic.downloadNeedsRepair)

        val cleared = reducer.reduce(
            generic,
            PlayerContract.Mutation.DownloadRepairChanged(null)
        )
        assertEquals(false, cleared.downloadNeedsRepair)
    }
}
