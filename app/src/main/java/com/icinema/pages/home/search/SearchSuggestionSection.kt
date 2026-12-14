package com.icinema.pages.home.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.semantics
import com.icinema.domain.model.Video
import com.icinema.ui.components.ICinemaMediaRow
import com.icinema.ui.components.ICinemaSectionHeader
import com.icinema.ui.components.ICinemaSelectionChip
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageContentPadding

private enum class HistoryGroup(val title: String, val clearLabel: String, val confirmation: String) {
    Videos("最近打开", "清空最近打开的影片", "清空后将无法恢复，不会影响搜索关键词或观看记录。"),
    Keywords("搜索历史", "清空搜索历史", "清空后将无法恢复，不会影响最近打开的影片或观看记录。")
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

    BoxWithConstraints(modifier.fillMaxWidth()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = pageContentPadding(maxWidth), vertical = ICinemaDesign.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)
        ) {
            if (recentVideos.isNotEmpty()) {
                item(key = "videos-title") {
                    HistoryHeader(HistoryGroup.Videos) { clearGroup = HistoryGroup.Videos }
                }
                items(recentVideos, key = { it.id }) { video ->
                    ICinemaMediaRow(
                        title = video.name,
                        subtitle = listOfNotNull(video.year, video.typeName).filter { it.isNotBlank() }
                            .joinToString(" · ").takeIf { it.isNotBlank() },
                        imageUrl = video.picThumb?.takeIf { it.isNotBlank() } ?: video.pic,
                        onClick = { onVideoClick(video.id) }
                    )
                }
            }
            if (searchHistory.isNotEmpty()) {
                item(key = "keywords-title") {
                    HistoryHeader(HistoryGroup.Keywords) { clearGroup = HistoryGroup.Keywords }
                }
                item(key = "keywords") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                        searchHistory.forEach { keyword ->
                            ICinemaSelectionChip(keyword, false, { onQuickSearch(keyword) })
                        }
                    }
                }
            }
            if (recentVideos.isEmpty() && searchHistory.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = "输入片名或关键词，找一部想看的影片。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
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
        ICinemaSectionHeader(group.title, modifier = Modifier.weight(1f))
        TextButton(
            onClick = onClear,
            modifier = Modifier.semantics { contentDescription = group.clearLabel }
        ) { Text("清空") }
    }
}
