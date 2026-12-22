package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.PlayableEpisode
import com.icinema.pages.detail.EpisodeDownloadState
import com.icinema.ui.components.ICinemaIconAction

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BatchDownloadSheet(
    videoTitle: String,
    sourceKey: String,
    episodes: List<PlayableEpisode>,
    downloadStates: Map<Int, EpisodeDownloadState>,
    submitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (List<PlayableEpisode>) -> Unit
) {
    var selected by rememberSaveable(videoTitle, sourceKey, episodes) { mutableStateOf(emptyList<Int>()) }
    val selectable = episodes.filter { it.isHls &&
        (downloadStates[it.index] ?: EpisodeDownloadState.AVAILABLE) == EpisodeDownloadState.AVAILABLE }
    val selectableIds = selectable.map { it.index }.toSet()
    val chosen = episodes.filter { it.index in selected && it.index in selectableIds }
    LaunchedEffect(selectableIds) { selected = selected.filter { it in selectableIds } }
    val sheetHeight = LocalConfiguration.current.screenHeightDp.dp * .7f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.fillMaxWidth().height(sheetHeight)
            .navigationBarsPadding().padding(horizontal = 20.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("batch-episode-list")) {
                item(key = "controls") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("批量下载", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                            Text("$videoTitle · $sourceKey", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        ICinemaIconAction("关闭批量下载", Icons.Default.Close, onDismiss)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { selected = selectable.map { it.index } },
                            enabled = !submitting && selectable.isNotEmpty()) { Text("全选未下载") }
                        TextButton(onClick = { selected = emptyList() }, enabled = !submitting && chosen.isNotEmpty()) { Text("清空选择") }
                    }
                    HorizontalDivider()
                }
                items(episodes, key = { it.index }) { episode ->
                    val state = downloadStates[episode.index] ?: EpisodeDownloadState.AVAILABLE
                    val enabled = !submitting && episode.index in selectableIds
                    val title = episode.title.ifBlank { "第${episode.index + 1}集" }
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(episode.index in selected && episode.index in selectableIds, enabled = enabled,
                            role = Role.Checkbox, onValueChange = { checked ->
                                selected = if (checked) selected + episode.index else selected - episode.index
                            })
                        .semantics { contentDescription = "选择$title" }
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = episode.index in selected && episode.index in selectableIds,
                            onCheckedChange = null, enabled = enabled)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                            Text(if (!episode.isHls) "暂不支持下载" else state.label,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state == EpisodeDownloadState.DOWNLOADED) {
                            Icon(Icons.Default.DownloadDone, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            Button(onClick = { onSubmit(chosen) }, enabled = !submitting && chosen.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp)) {
                Text(if (submitting) "正在加入下载…" else "下载已选 ${chosen.size} 集")
            }
        }
    }
}
