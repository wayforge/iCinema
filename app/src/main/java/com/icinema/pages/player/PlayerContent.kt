package com.icinema.pages.player

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.media3.exoplayer.ExoPlayer
import com.icinema.ui.theme.ICinemaDesign
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerContent(
    state: PlayerContract.UiState,
    chrome: PlayerChromeUi,
    progress: PlayerContract.ProgressUi,
    player: ExoPlayer?,
    onBackClick: () -> Unit,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    snackbarHostState: SnackbarHostState,
    onOpenAdFilter: () -> Unit = {}
) {
    val selectedSource = state.playSources.firstOrNull { it.key == state.selectedSourceKey }
    val sourceKeys = remember(state.playSources) { state.playSources.map { it.key } }

    AutoAcceptResumePrompt(
        resumePositionMs = chrome.resumePositionMs,
        onIntent = onIntent
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = ICinemaDesign.playerOverlay.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0) // The full-bleed canvas's control bands own insets.
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().consumeWindowInsets(padding)) {
            PlayerSheetHost(
                sheetMode = state.activeSheetMode,
                state = state,
                selectedSource = selectedSource,
                onDismiss = { onIntent(PlayerContract.UiIntent.DismissSheet) },
                onSelectEpisode = { onIntent(PlayerContract.UiIntent.SelectEpisode(it.episodeIndex, it.sourceKey, it.videoId)) },
                onRefreshCastDevices = { onIntent(PlayerContract.UiIntent.RefreshCastDevices) },
                onSelectCastDevice = { onIntent(PlayerContract.UiIntent.SelectCastDevice(it)) },
                onStopCasting = { onIntent(PlayerContract.UiIntent.StopCasting) }
            )
            PlayerSurfaceSection(
                chrome = chrome,
                progress = progress,
                player = player,
                onBackClick = onBackClick,
                onIntent = onIntent,
                modifier = Modifier.fillMaxSize(),
                isFullscreen = state.isFullscreen,
                onOpenAdFilter = onOpenAdFilter,
                sourceKeys = sourceKeys,
                selectedSourceKey = state.selectedSourceKey,
                episodePickerOpen = state.activeSheetMode == PlayerContract.SheetMode.Episodes
            )
        }
    }
}

@Composable
private fun AutoAcceptResumePrompt(
    resumePositionMs: Long?,
    onIntent: (PlayerContract.UiIntent) -> Unit
) {
    LaunchedEffect(resumePositionMs) {
        if (resumePositionMs != null) {
            delay(5_000L)
            onIntent(PlayerContract.UiIntent.AcceptResume)
        }
    }
}
