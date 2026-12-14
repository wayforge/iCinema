package com.icinema.pages.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.icinema.domain.model.PlaySource
import com.icinema.pages.widgets.EpisodeBrowseState
import com.icinema.pages.widgets.EpisodeItemUi
import com.icinema.pages.widgets.EpisodeTarget
import com.icinema.ui.theme.iCinemaTheme

@Composable
internal fun PlayerSheetHost(
    sheetMode: PlayerContract.SheetMode?,
    state: PlayerContract.UiState,
    selectedSource: PlaySource?,
    onDismiss: () -> Unit,
    onSelectEpisode: (EpisodeTarget) -> Unit,
    onRefreshCastDevices: () -> Unit,
    onSelectCastDevice: (String) -> Unit,
    onStopCasting: () -> Unit
) {
    val videoId = state.videoId
    val presented = state.presentedEpisode
    val episodeSource = state.playSources.firstOrNull { it.key == presented?.sourceKey } ?: selectedSource
    val sourceKey = episodeSource?.key
    var episodeBrowse by remember(videoId, sourceKey) { mutableStateOf(EpisodeBrowseState()) }
    if (sheetMode == null) return

    if (sheetMode == PlayerContract.SheetMode.Episodes) {
        if (videoId == null || episodeSource == null) return
        val episodes = remember(videoId, episodeSource) {
            episodeSource.episodes.map { episode ->
                EpisodeItemUi(EpisodeTarget(videoId, episodeSource.key, episode.index), episode.title,
                    canCopy = false, canCast = false, canDownload = false)
            }
        }
        val currentId = presented?.takeIf { it.sourceKey == episodeSource.key }
            ?.let { EpisodeTarget(videoId, it.sourceKey, it.index).id }
        PlayerEpisodePanel(
            items = episodes, contextKey = "$videoId/${episodeSource.key}", currentId = currentId,
            browseState = episodeBrowse, onBrowseChange = { episodeBrowse = it },
            isFullscreen = state.isFullscreen, onDismiss = onDismiss, onPlay = onSelectEpisode
        )
        return
    }

    if (sheetMode == PlayerContract.SheetMode.CastDevices) {
        // Match selectedPlaybackIdentity(), the target used when a device is chosen.
        val mediaLabel = listOfNotNull(state.video?.name, state.currentEpisode?.title, selectedSource?.key)
            .filter { it.isNotBlank() }.joinToString(" · ")
        PlayerCastDialog(
            state = state.castState, mediaLabel = mediaLabel, onDismiss = onDismiss,
            onRefresh = onRefreshCastDevices, onSelectDevice = onSelectCastDevice,
            onStopCasting = onStopCasting
        )
        return
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF111111, widthDp = 412, heightDp = 520)
@Composable
private fun PlayerEpisodeSheetPreview() {
    iCinemaTheme {
        val state = PlayerPreviewData.state()
        PlayerEpisodeContent(
            items = PlayerPreviewData.episodes.map {
                EpisodeItemUi(EpisodeTarget(1, "main", it.index), it.title, canCopy = false, canCast = false, canDownload = false)
            },
            contextKey = "1/main", currentId = EpisodeTarget(1, "main", state.selectedEpisodeIndex).id,
            browseState = EpisodeBrowseState(), onBrowseChange = {}, onPlay = {},
            modifier = Modifier.fillMaxSize()
        )
    }
}
