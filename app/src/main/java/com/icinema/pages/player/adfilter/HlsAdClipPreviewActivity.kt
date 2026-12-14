package com.icinema.pages.player.adfilter

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as PlayerUiR
import com.icinema.data.network.NetworkStatus
import com.icinema.pages.player.core.PlaybackMediaSourceFactory
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.PlayerOverlayTokens
import com.icinema.ui.theme.enableICinemaEdgeToEdge
import com.icinema.ui.theme.iCinemaTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class HlsAdClipPreviewActivity : ComponentActivity() {
    @Inject lateinit var playbackMediaSourceFactory: PlaybackMediaSourceFactory
    @Inject lateinit var hlsPlaybackGateway: HlsPlaybackGateway
    @Inject lateinit var network: NetworkStatus

    companion object {
        private const val EXTRA_SEGMENT_URL = "extra_segment_url"
        private const val EXTRA_PLAYLIST_URL = "extra_playlist_url"
        private const val EXTRA_TITLE = "extra_title"

        fun start(context: Context, playlistUrl: String, segmentUrl: String, title: String) {
            context.startActivity(
                Intent(context, HlsAdClipPreviewActivity::class.java).apply {
                    putExtra(EXTRA_PLAYLIST_URL, playlistUrl)
                    putExtra(EXTRA_SEGMENT_URL, segmentUrl)
                    putExtra(EXTRA_TITLE, title)
                }
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableICinemaEdgeToEdge()

        val playlistUrl = intent.getStringExtra(EXTRA_PLAYLIST_URL).orEmpty()
        val segmentUrl = intent.getStringExtra(EXTRA_SEGMENT_URL).orEmpty()
        if (segmentUrl.isBlank()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "广告片段" }

        setContent {
            iCinemaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    HlsAdClipPreviewScreen(
                        title = title,
                        playlistUrl = playlistUrl,
                        segmentUrl = segmentUrl,
                        playbackMediaSourceFactory = playbackMediaSourceFactory,
                        hlsPlaybackGateway = hlsPlaybackGateway,
                        online = network.online.collectAsStateWithLifecycle().value,
                        onBack = { finish() }
                    )
                }
            }
        }
    }
}

@Composable
private fun HlsAdClipPreviewScreen(
    title: String,
    playlistUrl: String,
    segmentUrl: String,
    playbackMediaSourceFactory: PlaybackMediaSourceFactory,
    hlsPlaybackGateway: HlsPlaybackGateway,
    online: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val overlay = ICinemaDesign.playerOverlay
    var playbackUrl by remember(playlistUrl, segmentUrl) { mutableStateOf<String?>(null) }
    var errorMessage by remember(playlistUrl, segmentUrl) { mutableStateOf<String?>(null) }

    LaunchedEffect(playlistUrl, segmentUrl, online) {
        if (playbackUrl != null) return@LaunchedEffect
        errorMessage = null
        hlsPlaybackGateway.prepareSegmentPreview(playlistUrl, segmentUrl)
            .onSuccess { playbackUrl = it }
            .onFailure { errorMessage = it.message ?: "广告片段准备失败" }
    }

    val player = remember(playbackUrl) {
        playbackUrl?.let { url ->
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(playbackMediaSourceFactory.createMediaSourceFactory())
                .build()
                .apply {
                    setMediaItem(
                        MediaItem.Builder()
                            .setUri(url)
                            .setMimeType(MimeTypes.VIDEO_MP2T)
                            .build()
                    )
                    prepare()
                    playWhenReady = true
                }
            }
    }

    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    Scaffold(
        topBar = {
            LibraryTopBar(title, onBack)
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(overlay.canvas),
            contentAlignment = Alignment.Center
        ) {
            when {
                player != null -> AndroidView(
                    factory = { viewContext -> createAdClipPlayerView(viewContext, overlay).apply { this.player = player } },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize()
                )
                errorMessage != null -> Text(errorMessage.orEmpty(), color = overlay.content, modifier = Modifier.padding(20.dp))
                else -> CircularProgressIndicator(color = overlay.action)
            }
        }
    }
}

internal fun createAdClipPlayerView(context: Context, overlay: PlayerOverlayTokens): PlayerView = PlayerView(context).apply {
    useController = true
    setShowPreviousButton(false)
    setShowNextButton(false)
    findViewById<View>(PlayerUiR.id.exo_controls_background)?.setBackgroundColor(overlay.controlScrim.toArgb())
    findViewById<ImageView>(PlayerUiR.id.exo_play_pause)?.setColorFilter(overlay.action.toArgb())
    (findViewById<View>(PlayerUiR.id.exo_progress) as? DefaultTimeBar)?.apply {
        setPlayedColor(overlay.action.toArgb())
        setScrubberColor(overlay.action.toArgb())
        setBufferedColor(overlay.secondaryContent.toArgb())
        setUnplayedColor(overlay.track.toArgb())
    }
}
