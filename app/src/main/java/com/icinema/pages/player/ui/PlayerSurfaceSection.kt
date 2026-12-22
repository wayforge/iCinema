package com.icinema.pages.player

import android.view.LayoutInflater
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.icinema.R
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.iCinemaTheme
import com.icinema.pages.player.core.hls.HlsAdRange
import com.icinema.pages.player.core.hls.HlsCachedRange
import com.icinema.pages.player.core.hls.HlsVideoLoadProgress
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val ControlsEnter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 3 }
private val ControlsExit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 3 }
private val BottomEnter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 }
private val BottomExit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 3 }

@Composable
internal fun PlayerSurfaceSection(
    chrome: PlayerChromeUi,
    progress: PlayerContract.ProgressUi,
    player: ExoPlayer?,
    onBackClick: () -> Unit,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    onOpenAdFilter: () -> Unit = {},
    sourceKeys: List<String> = emptyList(),
    selectedSourceKey: String? = null,
    episodePickerOpen: Boolean = false,
    videoSurface: (@Composable () -> Unit)? = null
) {
    val isPreview = LocalInspectionMode.current
    // Present the requested clock immediately; history/checkpoints retain the actual held frame.
    val timelineProgress = if (chrome.adPlayback.enabled && chrome.adPlayback.holding) {
        val target = chrome.adPlayback.targetMs.coerceIn(0L, progress.durationMs.coerceAtLeast(0L))
        // The old period's buffer is not evidence that this requested target is ready.
        progress.copy(positionMs = target, bufferedPositionMs = target)
    } else progress
    val cacheProgress = chrome.adPlayback.loading.takeIf { chrome.adPlayback.enabled && !chrome.castState.isCasting }
    var showErrorDetails by remember(chrome.errorDetail) { mutableStateOf(false) }
    val loadingVideo = chrome.adPlayback.holding || chrome.isLoading || chrome.isPreparing || chrome.isBuffering
    var showVideoLoading by remember { mutableStateOf(false) }
    LaunchedEffect(loadingVideo) {
        showVideoLoading = false
        if (loadingVideo) {
            delay(250L)
            showVideoLoading = true
        }
    }
    val touchSlop = LocalViewConfiguration.current.touchSlop

    // Local-first visibility for instant UI; keep in sync with VM.
    var controlsVisible by remember { mutableStateOf(chrome.controlsVisible) }
    LaunchedEffect(chrome.controlsVisible) {
        controlsVisible = chrome.controlsVisible
    }

    val latestOnIntent by rememberUpdatedState(onIntent)
    val latestGestureSeek by rememberUpdatedState(chrome.gestureSeekEnabled)
    val latestVisible by rememberUpdatedState(controlsVisible)
    val overlay = ICinemaDesign.playerOverlay
    val canChangeEpisode = chrome.currentEpisode != null && chrome.downloadRepair == null
    var showSettings by remember { mutableStateOf(false) }
    val canEditMarkers = chrome.currentEpisode != null && !chrome.isLoading && !chrome.isPreparing && !chrome.isBuffering && chrome.error == null &&
        chrome.downloadRepair == null && !chrome.castState.isCasting && !chrome.castState.isConnecting &&
        !chrome.adPlayback.holding && progress.durationMs > 0L
    BackHandler(enabled = chrome.markerEditing) { onIntent(PlayerContract.UiIntent.EndMarkerEditing) }
    LaunchedEffect(chrome.markerEditing) {
        if (chrome.markerEditing) {
            showSettings = false
            controlsVisible = true
        }
    }
    val episodePickerFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    var restoreEpisodeFocus by remember { mutableStateOf(false) }
    LaunchedEffect(episodePickerOpen, controlsVisible, windowInfo) {
        if (episodePickerOpen) {
            restoreEpisodeFocus = true
        } else if (restoreEpisodeFocus && controlsVisible && canChangeEpisode) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            withFrameNanos { }
            episodePickerFocus.requestFocus()
            restoreEpisodeFocus = false
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .background(overlay.canvas)
            .fillMaxSize()
    ) {
        val shortWindow = maxHeight < 300.dp
        if (videoSurface != null) videoSurface()
        else PlayerRuntimeSurface(player, isPreview, Modifier.fillMaxSize(), latestOnIntent)
        if (chrome.adPlayback.holding) {
            val frame = chrome.adPlayback.heldFrame
            if (frame != null) Image(frame.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize().background(overlay.canvas), contentScale = ContentScale.Fit)
            else AsyncImage(model = chrome.video?.pic, contentDescription = null,
                modifier = Modifier.fillMaxSize().background(overlay.canvas), contentScale = ContentScale.Fit)
        }

        // Full-screen scrim under chrome: tap toggles; horizontal drag seeks.
        PlayerInteractionScrim(
            controlsVisible = controlsVisible,
            gestureSeekEnabled = latestGestureSeek && !chrome.markerEditing,
            touchSlop = touchSlop,
            onToggleControls = {
                if (chrome.markerEditing) return@PlayerInteractionScrim
                val next = !latestVisible
                controlsVisible = next
                latestOnIntent(PlayerContract.UiIntent.SetControlsVisible(next))
            },
            onGestureSeek = { deltaMs ->
                latestOnIntent(PlayerContract.UiIntent.GestureSeek(deltaMs))
            },
            modifier = Modifier.fillMaxSize()
        )

        val blockingMessage = chrome.downloadRepair != null || chrome.error != null
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(controlsVisible || chrome.markerEditing, enter = ControlsEnter, exit = ControlsExit) {
                if (chrome.markerEditing) {
                    Row(modifier = Modifier.fillMaxWidth().background(overlay.controlScrim)
                             .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { latestOnIntent(PlayerContract.UiIntent.EndMarkerEditing) },
                            enabled = !chrome.markerSaving,
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "取消片头片尾设置" },
                            colors = playerTextButtonColors()) { Text("取消") }
                        Text("片头片尾 · ${selectedSourceKey.orEmpty()}", color = overlay.content,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                } else PlayerTopBar(
                    title = formatPlayerTitle(chrome.video?.name.orEmpty(), chrome.currentEpisode?.title.orEmpty()),
                    isCasting = chrome.castState.isCasting || chrome.castState.isConnecting,
                    canCast = chrome.currentEpisode?.isHls == true,
                    canChooseEpisodes = canChangeEpisode,
                    canMarkAd = chrome.currentEpisode?.isHls == true && !chrome.isLoading &&
                        !chrome.isPreparing && chrome.error == null && chrome.downloadRepair == null &&
                         !chrome.castState.isConnecting && !chrome.adPlayback.holding,
                    onBackClick = onBackClick,
                    onSettings = { showSettings = true },
                    episodePickerFocus = episodePickerFocus,
                    onIntent = latestOnIntent,
                    modifier = Modifier.fillMaxWidth().background(overlay.controlScrim)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 12.dp)
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                PlayerToastOverlay(
                    message = chrome.playerToast,
                    token = chrome.playerToastToken,
                    onDismiss = { latestOnIntent(PlayerContract.UiIntent.DismissPlayerToast) },
                    modifier = Modifier.align(Alignment.TopCenter).padding(4.dp)
                )
                when {
                    chrome.adPlayback.holding && chrome.adPlayback.error != null && chrome.error == null &&
                        chrome.downloadRepair == null -> Surface(
                        modifier = Modifier.align(Alignment.Center).widthIn(max = 360.dp).padding(12.dp),
                        shape = MaterialTheme.shapes.medium, color = overlay.panel, contentColor = overlay.panelContent
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(chrome.adPlayback.error,
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { latestOnIntent(PlayerContract.UiIntent.RetryAdPreparation) },
                                colors = playerTextButtonColors()) { Text("重试") }
                        }
                    }
                    chrome.downloadRepair != null && !chrome.isLoading -> DownloadRepairCard(
                        repair = chrome.downloadRepair, isOffline = chrome.isOffline,
                        onRepair = { latestOnIntent(PlayerContract.UiIntent.RepairDownload) }, onBack = onBackClick,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp)
                    )
                    chrome.error != null && !chrome.isLoading -> PlayerErrorCard(
                        message = chrome.error,
                        onRetry = if (chrome.isOffline) null else ({ latestOnIntent(PlayerContract.UiIntent.Retry) }),
                        onShowDetails = chrome.errorDetail?.takeUnless { chrome.isOffline }?.let { { showErrorDetails = true } },
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp)
                    )
                    chrome.resumePositionMs != null -> ResumePrompt(
                        positionMs = chrome.resumePositionMs,
                        onContinue = { latestOnIntent(PlayerContract.UiIntent.AcceptResume) },
                        onRestart = { latestOnIntent(PlayerContract.UiIntent.RestartFromBeginning) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    loadingVideo && showVideoLoading -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val loading = chrome.adPlayback.loading
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp).semantics { contentDescription = "视频加载中" },
                            color = overlay.action, strokeWidth = 2.dp
                        )
                        // Cached seeks only wait for a frame: no download card or progress text.
                        if (!chrome.adPlayback.waitingForFrame && loading.totalSegments > 0 && loading.bytesPerSecond > 0) {
                            val percent = (loading.cachedSegments * 100L / loading.totalSegments).toInt()
                            val speed = if (loading.bytesPerSecond >= 1024 * 1024) {
                                String.format(java.util.Locale.ROOT, "%.1f MiB/s", loading.bytesPerSecond / (1024.0 * 1024))
                            } else "${loading.bytesPerSecond / 1024} KiB/s"
                            Text("$speed · 缓存 $percent%（按片段）", color = overlay.content,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            AnimatedVisibility((controlsVisible || chrome.markerEditing) && (!blockingMessage || chrome.markerEditing), enter = BottomEnter, exit = BottomExit) {
                val band = Modifier.fillMaxWidth().background(overlay.controlScrim)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                BoxWithConstraints(band) {
                    val transportWidth = ICinemaDesign.sizes.touchMin * 5
                    val clockStyle = MaterialTheme.typography.labelMedium
                    val textMeasurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val clockWidth = remember(progress.durationMs, clockStyle, textMeasurer, density) {
                        with(density) {
                            val sample = formatDuration(progress.durationMs).map { if (it.isDigit()) '8' else it }.joinToString("")
                            textMeasurer.measure(sample, style = clockStyle, maxLines = 1).size.width.toDp() + 2.dp
                        }
                    }
                    val timelineWidth = maxOf(ICinemaDesign.sizes.touchMin, clockWidth * 2 + 8.dp)
                    val inlineClocks = shortWindow && maxWidth >= timelineWidth + ICinemaDesign.sizes.touchMin + 8.dp
                    if (chrome.markerEditing) {
                        Column(Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * .7f).verticalScroll(rememberScrollState())) {
                            PlayerMarkerTools(chrome, canEditMarkers && !chrome.markerSaving, latestOnIntent)
                        }
                    } else if (shortWindow && maxWidth >= transportWidth + 8.dp + timelineWidth) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PlayerTransportControls(chrome, latestOnIntent, Modifier.width(transportWidth))
                            PlayerTimeline(timelineProgress, latestOnIntent, clockWidth, Modifier.weight(1f),
                                adRanges = chrome.adPlayback.ads, cacheProgress = cacheProgress)
                        }
                    } else {
                        Column {
                            PlayerTransportControls(chrome, latestOnIntent)
                            PlayerTimeline(timelineProgress, latestOnIntent, clockWidth, Modifier.fillMaxWidth(), inlineClocks,
                                adRanges = chrome.adPlayback.ads, cacheProgress = cacheProgress)
                        }
                    }
                }
            }
        }

        if (showSettings) PlayerSettingsDialog(
            chrome, isFullscreen, { showSettings = false }, latestOnIntent, onOpenAdFilter,
            sourceKeys, selectedSourceKey, canEditMarkers
        )

        if (showErrorDetails && chrome.errorDetail != null) {
            AlertDialog(
                onDismissRequest = { showErrorDetails = false },
                title = { Text("播放错误详情") },
                text = {
                    Text(
                        text = chrome.errorDetail,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showErrorDetails = false }) { Text("关闭") }
                }
            )
        }
    }
}

@Composable
private fun PlayerInteractionScrim(
    controlsVisible: Boolean,
    gestureSeekEnabled: Boolean,
    touchSlop: Float,
    onToggleControls: () -> Unit,
    onGestureSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .semantics {
                onClick(label = if (controlsVisible) "隐藏播放控件" else "显示播放控件") {
                    onToggleControls()
                    true
                }
            }
            .pointerInput(gestureSeekEnabled, touchSlop) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var totalDragX = 0f
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (!dragging) {
                                onToggleControls()
                            } else if (gestureSeekEnabled) {
                                onGestureSeek((totalDragX * 180L).toLong())
                            }
                            change.consume()
                            break
                        }
                        val dx = change.positionChange().x
                        totalDragX += dx
                        if (!dragging && abs(totalDragX) >= touchSlop) {
                            dragging = true
                        }
                        change.consume()
                    }
                }
            }
    )
}

@Composable
private fun PlayerRuntimeSurface(
    player: ExoPlayer?,
    isPreview: Boolean,
    modifier: Modifier = Modifier,
    onIntent: (PlayerContract.UiIntent) -> Unit = {}
) {
    if (isPreview || player == null) {
        PreviewPlayerPlaceholder(modifier = modifier)
        return
    }
    val latestOnIntent by rememberUpdatedState(onIntent)
    DisposableEffect(player) {
        onDispose { latestOnIntent(PlayerContract.UiIntent.FrameCaptureAvailable(null, null)) }
    }

    AndroidView(
        factory = { context ->
            (LayoutInflater.from(context).inflate(R.layout.player_view_texture, null) as PlayerView).apply {
                useController = false
                controllerAutoShow = false
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
                this.player = player
                setKeepContentOnPlayerReset(true)
            }
        },
        update = { view ->
            if (view.player !== player) {
                view.player = player
            }
            view.useController = false
            view.isClickable = false
            view.isFocusable = false
            val texture = view.videoSurfaceView as? TextureView
            latestOnIntent(PlayerContract.UiIntent.FrameCaptureAvailable(
                capture = texture?.let { surface -> {
                    if (!surface.isAvailable || surface.width <= 0 || surface.height <= 0) null else {
                        val scale = minOf(1f, 1280f / maxOf(surface.width, surface.height))
                        surface.getBitmap((surface.width * scale).toInt().coerceAtLeast(1),
                            (surface.height * scale).toInt().coerceAtLeast(1))
                    }
                } },
                timestamp = texture?.let { surface -> { surface.surfaceTexture?.timestamp ?: 0L } }
            ))
        },
        modifier = modifier
    )
}

@Composable
private fun PreviewPlayerPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                colors = listOf(Color(0xFF090909), Color(0xFF181818), Color(0xFF101A22))
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = ICinemaDesign.playerOverlay.panel
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = ICinemaDesign.playerOverlay.content
                )
                Text(
                    text = "Player Preview",
                    color = ICinemaDesign.playerOverlay.content,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Preview 模式下使用静态占位，不依赖真实播放器 runtime。",
                    color = ICinemaDesign.playerOverlay.secondaryContent,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun DownloadRepairCard(
    repair: PlayerContract.DownloadRepair,
    isOffline: Boolean,
    onRepair: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val message = when (repair) {
        PlayerContract.DownloadRepair.Needed -> "这集的本地下载不完整。联网后可恢复，已下载的部分会保留。"
        PlayerContract.DownloadRepair.Queued -> if (isOffline) "已排队，联网后会恢复下载。你可以先返回。"
            else "已加入下载队列。你可以先返回。"
        PlayerContract.DownloadRepair.Downloading -> "正在恢复离线播放。你可以先返回，下载会继续。"
        PlayerContract.DownloadRepair.Failed -> "暂时无法恢复这集的离线播放。已下载的部分会保留，可以稍后再试。"
        PlayerContract.DownloadRepair.Ready -> "下载已恢复，正在继续播放。"
    }
    Surface(
        modifier = modifier.widthIn(max = 400.dp),
        shape = MaterialTheme.shapes.large,
        color = ICinemaDesign.playerOverlay.panel,
        contentColor = ICinemaDesign.playerOverlay.panelContent
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (repair == PlayerContract.DownloadRepair.Needed || repair == PlayerContract.DownloadRepair.Failed) {
                Button(onClick = onRepair, colors = playerButtonColors()) {
                    Text(if (isOffline) "联网后恢复" else "恢复离线播放")
                }
            }
            TextButton(onClick = onBack, colors = playerTextButtonColors()) { Text("返回下载管理") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerErrorCard(
    message: String,
    onRetry: (() -> Unit)?,
    onShowDetails: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        color = ICinemaDesign.playerOverlay.panel,
        contentColor = ICinemaDesign.playerOverlay.panelContent
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = message,
                textAlign = TextAlign.Center
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onRetry != null) {
                    Button(onClick = onRetry, colors = playerButtonColors()) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("重试")
                    }
                }
                if (onShowDetails != null) {
                    TextButton(onClick = onShowDetails, colors = playerTextButtonColors()) {
                        Text("查看错误")
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTopBar(
    title: String,
    isCasting: Boolean,
    canCast: Boolean,
    canChooseEpisodes: Boolean,
    canMarkAd: Boolean,
    onBackClick: () -> Unit,
    onSettings: () -> Unit,
    episodePickerFocus: FocusRequester,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    val overlay = ICinemaDesign.playerOverlay
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBackClick) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = overlay.content)
        }
        Text(title, color = overlay.content, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(
            onClick = { onIntent(PlayerContract.UiIntent.OpenSheet(PlayerContract.SheetMode.Episodes)) },
            enabled = canChooseEpisodes,
            modifier = Modifier.focusRequester(episodePickerFocus)
        ) {
            Icon(Icons.AutoMirrored.Filled.PlaylistPlay, "选集", tint = if (canChooseEpisodes) overlay.content else overlay.secondaryContent)
        }
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.OpenCastFlow) }, enabled = canCast || isCasting) {
            Icon(if (isCasting) Icons.Filled.CastConnected else Icons.Filled.Cast,
                contentDescription = if (isCasting) "投屏中" else "投屏",
                tint = if (canCast || isCasting) overlay.content else overlay.secondaryContent)
        }
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.MarkCurrentSegmentAsAd) }, enabled = canMarkAd) {
            Icon(Icons.Filled.Report, contentDescription = "标记当前片段为广告",
                tint = if (canMarkAd) overlay.content else overlay.secondaryContent.copy(alpha = .45f))
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Filled.MoreVert, "播放设置", tint = overlay.content)
        }
    }
}

@Composable
private fun playerButtonColors() = ButtonDefaults.buttonColors(
    containerColor = ICinemaDesign.playerOverlay.action,
    contentColor = ICinemaDesign.playerOverlay.onAction
)

@Composable
private fun playerTextButtonColors() = ButtonDefaults.textButtonColors(contentColor = ICinemaDesign.playerOverlay.content)

@Composable
private fun PlayerTransportControls(
    chrome: PlayerChromeUi,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val overlay = ICinemaDesign.playerOverlay
    val playing = if (chrome.adPlayback.holding) chrome.adPlayback.willResume else chrome.isPlaying
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.PlayPrevious) }, enabled = chrome.canPlayPrevious) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = "上一集",
                tint = if (chrome.canPlayPrevious) overlay.content else overlay.secondaryContent)
        }
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.SeekBackward) }) {
            Icon(Icons.Filled.Replay10, contentDescription = "后退10秒", tint = overlay.content)
        }
        FilledIconButton(onClick = { onIntent(PlayerContract.UiIntent.TogglePlayPause) },
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = overlay.action, contentColor = overlay.onAction)) {
            Icon(
                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (playing) "暂停" else "播放"
            )
        }
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.SeekForward) }) {
            Icon(Icons.Filled.Forward10, contentDescription = "前进10秒", tint = overlay.content)
        }
        IconButton(onClick = { onIntent(PlayerContract.UiIntent.PlayNext) }, enabled = chrome.canPlayNext) {
            Icon(Icons.Filled.SkipNext, contentDescription = "下一集",
                tint = if (chrome.canPlayNext) overlay.content else overlay.secondaryContent)
        }
    }
}

@Composable
private fun PlayerTimeline(
    progress: PlayerContract.ProgressUi,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    clockWidth: Dp,
    modifier: Modifier = Modifier,
    inlineClocks: Boolean = false,
    adRanges: List<HlsAdRange> = emptyList(),
    cacheProgress: HlsVideoLoadProgress? = null
) {
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    val displayPosition = if (scrubbing) scrubPositionMs else progress.positionMs

    val scrubber: @Composable (Modifier) -> Unit = { trackModifier ->
        ScrubbableTimelineBar(
            currentPositionMs = displayPosition,
            durationMs = progress.durationMs,
            bufferedPositionMs = progress.bufferedPositionMs,
            adRanges = adRanges,
            cachedRanges = cacheProgress?.cachedRanges,
            temporaryCache = cacheProgress?.temporary == true,
            onScrubStart = {
                scrubbing = true
                scrubPositionMs = progress.positionMs
                onIntent(PlayerContract.UiIntent.ScrubStarted)
            },
            onScrub = { positionMs ->
                scrubbing = true
                scrubPositionMs = positionMs
            },
            onScrubEnd = { positionMs ->
                scrubbing = false
                scrubPositionMs = positionMs
                onIntent(PlayerContract.UiIntent.SeekTo(positionMs))
                onIntent(PlayerContract.UiIntent.ScrubEnded)
            },
            onScrubCancel = {
                scrubbing = false
                onIntent(PlayerContract.UiIntent.ScrubEnded)
            },
            onSeek = { onIntent(PlayerContract.UiIntent.SeekTo(it)) },
            onStep = { onIntent(if (it) PlayerContract.UiIntent.SeekForward else PlayerContract.UiIntent.SeekBackward) },
            modifier = trackModifier.height(ICinemaDesign.sizes.touchMin)
        )
    }
    Column(modifier) {
        if (inlineClocks) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PlayerClock(displayPosition, clockWidth, TextAlign.Start)
                scrubber(Modifier.weight(1f))
                PlayerClock(progress.durationMs, clockWidth, TextAlign.End)
            }
        } else {
            scrubber(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PlayerClock(displayPosition, clockWidth, TextAlign.Start)
                PlayerClock(progress.durationMs, clockWidth, TextAlign.End)
            }
        }
    }
    val selectedAd = adRanges.firstOrNull { displayPosition in it }
    if (scrubbing && selectedAd != null) Text(
        "广告 ${formatDuration(selectedAd.startMs)}–${formatDuration(selectedAd.endMs)} · 将跳至 ${formatDuration(selectedAd.endMs)}",
        color = ICinemaDesign.playerOverlay.adTrack, style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun PlayerClock(positionMs: Long, width: Dp, alignment: TextAlign) {
    Text(formatDuration(positionMs), color = ICinemaDesign.playerOverlay.secondaryContent,
        modifier = Modifier.width(width), style = MaterialTheme.typography.labelMedium,
        maxLines = 1, softWrap = false, textAlign = alignment)
}

@Composable
private fun PlayerToastOverlay(
    message: String?,
    token: Long,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (message.isNullOrBlank()) return

    LaunchedEffect(token, message) {
        delay(2_200L)
        onDismiss()
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = ICinemaDesign.playerOverlay.panel,
        contentColor = ICinemaDesign.playerOverlay.panelContent,
        shadowElevation = 6.dp
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResumePrompt(
    positionMs: Long,
    onContinue: () -> Unit,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        color = ICinemaDesign.playerOverlay.panel,
        contentColor = ICinemaDesign.playerOverlay.panelContent
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "上次观看到 ${formatDuration(positionMs)}，是否继续？",
                style = MaterialTheme.typography.bodyMedium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.align(Alignment.End)
            ) {
                TextButton(onClick = onRestart, colors = playerTextButtonColors()) {
                    Text("从头播放")
                }
                Button(onClick = onContinue, colors = playerButtonColors()) {
                    Text("继续播放")
                }
            }
        }
    }
}

@Composable
private fun ScrubbableTimelineBar(
    currentPositionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onSeek: (Long) -> Unit,
    onStep: (forward: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    adRanges: List<HlsAdRange> = emptyList(),
    cachedRanges: List<HlsCachedRange>? = null,
    temporaryCache: Boolean = false
) {
    val overlay = ICinemaDesign.playerOverlay
    val trackColor = if (cachedRanges != null) overlay.track.copy(alpha = .45f) else overlay.track
    val bufferedColor = overlay.bufferedTrack
    val playedColor = overlay.action
    val handleColor = overlay.action
    val clampedDuration = durationMs.coerceAtLeast(1L)
    val playedProgress = (currentPositionMs.toFloat() / clampedDuration.toFloat()).coerceIn(0f, 1f)
    val bufferedProgress = (bufferedPositionMs.toFloat() / clampedDuration.toFloat()).coerceIn(0f, 1f)

    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)
    var focused by remember { mutableStateOf(false) }

    Canvas(
        modifier = modifier.semantics {
            contentDescription = "播放进度"
            if (durationMs > 0L) {
                progressBarRangeInfo = ProgressBarRangeInfo(playedProgress, 0f..1f)
                val ad = adRanges.firstOrNull { currentPositionMs in it }
                stateDescription = "${formatDuration(currentPositionMs)} / ${formatDuration(durationMs)}" +
                    (if (ad != null) "，广告区间，跳转至 ${formatDuration(ad.endMs)}"
                    else if (adRanges.isNotEmpty()) "，${adRanges.size} 处广告以斜纹标记" else "") +
                    (if (cachedRanges != null) {
                        val local = cachedRanges.any { currentPositionMs >= it.startMs && currentPositionMs < it.endMs }
                        if (local) "，目标已有本地缓存，仍需检查与解码" else "，目标暂无完整本地缓存"
                    } else "") + (if (temporaryCache) "，本地缓存含临时资源，可能被回收" else "")
                setProgress { value ->
                    if (!value.isFinite()) false else {
                        onSeek((value.coerceIn(0f, 1f) * durationMs).toLong())
                        true
                    }
                }
            }
        }.onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || durationMs <= 0L) return@onKeyEvent false
            when (event.key) {
                Key.DirectionRight -> onStep(true)
                Key.DirectionLeft -> onStep(false)
                else -> return@onKeyEvent false
            }
            true
        }.onFocusChanged { focused = it.isFocused }
            .focusable(enabled = durationMs > 0L)
            .pointerInput(durationMs) {
            if (durationMs <= 0L) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                fun positionForX(x: Float): Long {
                    val fraction = (x / size.width.toFloat()).coerceIn(0f, 1f)
                    return (fraction * clampedDuration).toLong()
                }
                latestOnScrubStart()
                var committed = false
                try {
                    latestOnScrub(positionForX(down.position.x))
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        val position = positionForX(change.position.x)
                        latestOnScrub(position)
                        change.consume()
                        if (!change.pressed) {
                            committed = true
                            latestOnScrubEnd(position)
                            break
                        }
                    }
                } finally {
                    if (!committed) latestOnScrubCancel()
                }
            }
        }
    ) {
        val trackHeight = 4.dp.toPx()
        val activeTrackHeight = 5.dp.toPx()
        val cornerRadius = trackHeight / 2f
        val centerY = size.height / 2f
        val trackTop = centerY - trackHeight / 2f
        val playedWidth = size.width * playedProgress
        val bufferedWidth = size.width * bufferedProgress

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, trackTop),
            size = Size(size.width, trackHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius, cornerRadius)
        )
        if (cachedRanges != null) {
            // Local bytes, not the player's moving read buffer. Preserve gaps even when
            // later segments are ready; played progress is layered over this same track.
            cachedRanges.forEach { range ->
                val left = (size.width * range.startMs.toDouble() / clampedDuration).toFloat().coerceIn(0f, size.width)
                val right = (size.width * range.endMs.toDouble() / clampedDuration).toFloat().coerceIn(0f, size.width)
                if (right > left) drawRect(overlay.cachedTrack, Offset(left, trackTop), Size(right - left, trackHeight))
            }
        } else if (bufferedWidth > playedWidth) {
            // No local range information for ordinary playback/casting: keep its buffer UI.
            drawRoundRect(
                color = bufferedColor,
                topLeft = Offset(playedWidth, trackTop),
                size = Size(bufferedWidth - playedWidth, trackHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius, cornerRadius)
            )
        }
        drawRoundRect(
            color = playedColor,
            topLeft = Offset(0f, centerY - activeTrackHeight / 2f),
            size = Size(playedWidth, activeTrackHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                activeTrackHeight / 2f,
                activeTrackHeight / 2f
            )
        )
        adRanges.forEach { ad ->
            val left = (size.width * ad.startMs.toDouble() / clampedDuration).toFloat().coerceIn(0f, size.width)
            val right = maxOf(left + 3.dp.toPx(),
                (size.width * ad.endMs.toDouble() / clampedDuration).toFloat()).coerceAtMost(size.width)
            val height = 6.dp.toPx()
            drawRect(overlay.canvas, Offset(left, centerY - height / 2f - 1.dp.toPx()),
                Size((right - left).coerceAtLeast(0f), height + 2.dp.toPx()))
            drawRect(overlay.adTrack, Offset(left, centerY - height / 2f), Size((right - left).coerceAtLeast(0f), height))
            clipRect(left, centerY - height / 2f, right, centerY + height / 2f) {
                var x = left - height
                while (x < right) {
                    drawLine(overlay.canvas.copy(alpha = .6f), Offset(x, centerY + height / 2f),
                        Offset(x + height, centerY - height / 2f), strokeWidth = 1.dp.toPx())
                    x += 5.dp.toPx()
                }
            }
        }
        drawCircle(
            color = handleColor,
            radius = 7.dp.toPx(),
            center = Offset(playedWidth.coerceIn(0f, size.width), centerY)
        )
        if (focused) {
            val inset = 2.dp.toPx()
            drawRoundRect(
                color = overlay.content,
                topLeft = Offset(inset, inset),
                size = Size((size.width - inset * 2).coerceAtLeast(0f), size.height - inset * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()),
                style = Stroke(inset)
            )
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

private fun formatPlayerTitle(videoTitle: String, episodeTitle: String): String {
    val normalizedVideoTitle = videoTitle.trim()
    val normalizedEpisodeTitle = episodeTitle.trim()
    return when {
        normalizedVideoTitle.isBlank() -> normalizedEpisodeTitle
        normalizedEpisodeTitle.isBlank() -> normalizedVideoTitle
        else -> "$normalizedVideoTitle($normalizedEpisodeTitle)"
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF111111, widthDp = 412, heightDp = 280)
@Composable
private fun PlayerSurfaceSectionPreview() {
    val state = PlayerPreviewData.state()
    iCinemaTheme {
        PlayerSurfaceSection(
            chrome = state.toChromeUi(),
            progress = PlayerContract.ProgressUi(
                positionMs = state.currentPositionMs,
                durationMs = state.durationMs,
                bufferedPositionMs = state.bufferedPositionMs
            ),
            player = null,
            onBackClick = {},
            onIntent = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF111111, widthDp = 915, heightDp = 412)
@Composable
private fun PlayerSurfaceSectionFullscreenPreview() {
    val state = PlayerPreviewData.state().copy(isFullscreen = true)
    iCinemaTheme {
        PlayerSurfaceSection(
            chrome = state.toChromeUi(),
            progress = PlayerContract.ProgressUi(
                positionMs = state.currentPositionMs,
                durationMs = state.durationMs,
                bufferedPositionMs = state.bufferedPositionMs
            ),
            player = null,
            onBackClick = {},
            onIntent = {}
        )
    }
}
