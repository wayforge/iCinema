package com.icinema.pages.detail.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.pages.detail.EpisodeDownloadState
import com.icinema.pages.widgets.*
import kotlinx.coroutines.flow.first

@Composable
internal fun DetailPlaybackSection(
    videoId: Long,
    currentSource: String?,
    currentEpisodes: List<PlayableEpisode>,
    selectedEpisode: Int,
    history: WatchHistoryItem?,
    browseState: EpisodeBrowseState,
    onBrowseChange: (EpisodeBrowseState) -> Unit,
    onPlay: (EpisodeTarget) -> Unit,
    onCopyEpisodeLink: (label: String, url: String) -> Unit,
    onCast: (EpisodeTarget) -> Unit,
    onDownload: (EpisodeTarget) -> Unit,
    videoTitle: String? = null,
    markers: PlaybackMarkers = PlaybackMarkers(),
    markerSaving: Boolean = false,
    onToggleMarkers: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    downloadStates: Map<Int, EpisodeDownloadState> = emptyMap(),
    batchSubmitting: Boolean = false,
    onDownloadBatch: ((List<PlayableEpisode>) -> Unit)? = null
) {
    val contextKey = "$videoId/$currentSource"
    val entries = remember(videoId, currentSource, currentEpisodes, downloadStates) {
        currentEpisodes.map { EpisodeItemUi(EpisodeTarget(videoId, currentSource.orEmpty(), it.index), it.title,
            canCast = it.isHls, canDownload = it.isHls,
            isDownloaded = downloadStates[it.index] == EpisodeDownloadState.DOWNLOADED) }
    }
    val targetId = entries.firstOrNull { it.target.episodeIndex == selectedEpisode }?.id
    val historyId = history?.takeIf { it.videoId == videoId && it.sourceKey == currentSource }
        ?.let { saved -> entries.firstOrNull { it.target.episodeIndex == saved.episodeIndex }?.id }
    var pickerContext by remember { mutableStateOf<String?>(null) }
    val expanded = pickerContext == contextKey
    var menu by remember { mutableStateOf<EpisodeTarget?>(null) }
    var batchOpen by remember(contextKey) { mutableStateOf(false) }
    val fullPickerFocus = remember { FocusRequester() }
    val sectionFocus = remember { FocusRequester() }
    val pickerCloseFocus = remember { FocusRequester() }
    var restoreFocus by remember { mutableStateOf(false) }
    val stateLabel = when {
        history == null || historyId == null -> "${entries.size} 集可播放"
        history.completed && selectedEpisode == history.episodeIndex -> "已看完 · ${history.episodeTitle}"
        history.completed -> "接着观看 · ${entries.firstOrNull { it.id == targetId }?.displayTitle.orEmpty()}"
        else -> "上次观看 · ${history.episodeTitle}"
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = episodeColumnCount(maxWidth.value, LocalDensity.current.fontScale, entries.map { it.title })
        val hasMore = entries.size > columns * 3
        val previewBounds = episodePreviewBounds(entries.indexOfFirst { it.id == targetId }.coerceAtLeast(0), entries.size, columns)
        val menuPosition = entries.indexOfFirst { it.target == menu }
        val menuItem = entries.getOrNull(menuPosition)?.takeIf { expanded || menuPosition in previewBounds }
        LaunchedEffect(menu, menuItem, pickerContext, expanded) {
            if (pickerContext != null && !expanded) {
                pickerContext = null
                menu = null
                restoreFocus = true
            } else if (menu != null && menuItem == null) {
                menu = null
                restoreFocus = true
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("选集", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() }
                        .then(if (hasMore) Modifier else Modifier.focusRequester(sectionFocus).focusable()))
                if (currentSource != null) {
                    val enabled = markers.introEndMs != null && markers.introEnabled ||
                        markers.outroStartMs != null && markers.outroEnabled
                    Row(Modifier.heightIn(min = 48.dp)
                        .semantics { contentDescription = "启用片头片尾" }
                        .toggleable(enabled, enabled = !markerSaving, role = Role.Switch, onValueChange = onToggleMarkers),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("片头片尾", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Switch(checked = enabled, onCheckedChange = null, enabled = !markerSaving)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (entries.isEmpty()) "当前视频没有可用播放源" else stateLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (hasMore) {
                    FilledTonalButton(
                        onClick = {
                            fullPickerFocus.requestFocus()
                            pickerContext = contextKey
                        },
                        modifier = Modifier.focusRequester(fullPickerFocus).heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(start = 12.dp, end = 8.dp)
                    ) {
                        Text("全部${entries.size}集")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
                    }
                }
            }
            if (onDownloadBatch != null && currentEpisodes.any { it.isHls }) {
                TextButton(onClick = { batchOpen = true }, enabled = !batchSubmitting,
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Download, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("批量下载")
                }
            }
            EpisodePreview(entries, targetId, onPlay, { menu = it }, resumeId = historyId)
        }

        val episodeMenu: @Composable () -> Unit = {
            if (menuItem != null) {
                EpisodeActionsDialog(menuItem, { menu = null },
                    onCopy = {
                        val episode = currentEpisodes.firstOrNull { it.index == menuItem.target.episodeIndex }
                        menu = null
                        if (episode != null) onCopyEpisodeLink(menuItem.displayTitle, episode.url)
                    },
                    onCast = { menu = null; onCast(menuItem.target) },
                    onDownload = { menu = null; onDownload(menuItem.target) })
            }
        }
        if (expanded) {
            EpisodePickerModal(onDismiss = {
                pickerContext = null
                menu = null
                restoreFocus = true
            }, title = "全部选集 · ${entries.size}集", subtitle = videoTitle,
                closeFocusRequester = pickerCloseFocus) {
                EpisodePickerContent(entries, contextKey, targetId, browseState, onBrowseChange,
                    onPlay = { pickerContext = null; onPlay(it) }, onMore = { menu = it }, resumeId = historyId,
                    statusLabel = stateLabel)
                if (restoreFocus) RestoreEpisodeFocus(pickerCloseFocus) { restoreFocus = false }
                episodeMenu()
            }
        } else {
            if (restoreFocus) RestoreEpisodeFocus(if (hasMore) fullPickerFocus else sectionFocus) { restoreFocus = false }
            episodeMenu()
        }
        if (batchOpen && onDownloadBatch != null) {
            key(contextKey) {
                BatchDownloadSheet(videoTitle.orEmpty(), currentSource.orEmpty(), currentEpisodes, downloadStates,
                    batchSubmitting, onDismiss = { batchOpen = false }, onSubmit = {
                        onDownloadBatch(it)
                        batchOpen = false
                    })
            }
        }
    }
}

@Composable
private fun RestoreEpisodeFocus(requester: FocusRequester, onRestored: () -> Unit) {
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(windowInfo, requester) {
        // The originating window regains focus asynchronously after a native dialog closes.
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        withFrameNanos { }
        requester.requestFocus()
        onRestored()
    }
}
