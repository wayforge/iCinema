package com.icinema.pages.home.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.Video
import com.icinema.pages.home.components.PosterCard

private enum class HistoryGroup(val title: String, val clearLabel: String, val confirmation: String) {
    Videos("最近打开", "清空最近打开的影片", "清空后将无法恢复，不会影响搜索关键词或观看记录。"),
    Keywords("最近搜索", "清空搜索历史", "清空后将无法恢复，不会影响最近打开的影片或观看记录。")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchSuggestionSection(
    recentVideos: List<Video>,
    searchHistory: List<String>,
    onVideoClick: (Long) -> Unit,
    onQuickSearch: (String) -> Unit,
    onClearRecentVideos: () -> Unit,
    onClearSearchHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var clearGroup by rememberSaveable { mutableStateOf<HistoryGroup?>(null) }
    clearGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { clearGroup = null },
            title = { Text("${group.clearLabel}？") },
            text = { Text(group.confirmation) },
            confirmButton = {
                TextButton(onClick = {
                    clearGroup = null
                    when (group) {
                        HistoryGroup.Videos -> onClearRecentVideos()
                        HistoryGroup.Keywords -> onClearSearchHistory()
                    }
                }) { Text("确认清空") }
            },
            dismissButton = { TextButton(onClick = { clearGroup = null }) { Text("取消") } }
        )
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        if (recentVideos.isNotEmpty()) {
            item(key = "videos-title", span = { GridItemSpan(maxLineSpan) }) {
                HistoryHeader(HistoryGroup.Videos) { clearGroup = HistoryGroup.Videos }
            }
            items(recentVideos, key = { it.id }) { video ->
                PosterCard(video = video, onClick = { onVideoClick(video.id) })
            }
        }
        if (searchHistory.isNotEmpty()) {
            item(key = "keywords-title", span = { GridItemSpan(maxLineSpan) }) {
                HistoryHeader(HistoryGroup.Keywords) { clearGroup = HistoryGroup.Keywords }
            }
            item(key = "keywords", span = { GridItemSpan(maxLineSpan) }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    searchHistory.forEach { keyword ->
                        AssistChip(onClick = { onQuickSearch(keyword) }, label = { Text(keyword) })
                    }
                }
            }
        }
        if (recentVideos.isEmpty() && searchHistory.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "输入片名或关键词，找一部想看的影片。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HistoryHeader(group: HistoryGroup, onClear: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = group.title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }
        )
        TextButton(
            onClick = onClear,
            modifier = Modifier.semantics { contentDescription = group.clearLabel }
        ) { Text("清空") }
    }
}
