package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.icinema.pages.widgets.EpisodePicker
import com.icinema.pages.widgets.EpisodePickerItem
import com.icinema.domain.model.PlaySource
import com.icinema.domain.model.PlayableEpisode

@Composable
internal fun DetailPlaybackSection(
    playSources: List<PlaySource>,
    onSelectPlaySource: (String) -> Unit,
    currentSource: String?,
    currentEpisodes: List<PlayableEpisode>,
    selectedRange: Int,
    selectedEpisode: Int,
    onSelectRange: (Int) -> Unit,
    onSelectEpisode: (Int) -> Unit,
    onCopyEpisodeLink: (label: String, url: String) -> Unit,
    onCastEpisode: (Int) -> Unit,
    onDownloadEpisode: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionTitle(
                text = "选集",
                subtitle = playbackSubtitle(
                    currentSource = currentSource.takeIf { playSources.size == 1 },
                    episodeCount = currentEpisodes.size
                )
            )

            if (playSources.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(playSources, key = { _, source -> source.key }) { _, source ->
                        FilterChip(selected = source.key == currentSource,
                            onClick = { onSelectPlaySource(source.key) },
                            label = { Text(source.key) })
                    }
                }
            }

            if (currentEpisodes.isEmpty()) {
                EmptyPlaybackMessage()
            } else {
                val pickerItems = remember(currentEpisodes) {
                    currentEpisodes.map { episode ->
                        EpisodePickerItem(
                            index = episode.index,
                            title = episode.title,
                            canCast = true,
                            canDownload = true
                        )
                    }
                }
                EpisodePicker(
                    episodes = pickerItems,
                    selectedEpisode = selectedEpisode,
                    selectedRange = selectedRange,
                    onSelectRange = onSelectRange,
                    onSelectEpisode = onSelectEpisode,
                    onCopyEpisodeLink = { index, title ->
                        val url = currentEpisodes.firstOrNull { it.index == index }?.url.orEmpty()
                        if (url.isNotBlank()) {
                            onCopyEpisodeLink(title.ifBlank { "第${index + 1}集" }, url)
                        }
                    },
                    onCastEpisode = onCastEpisode,
                    onDownloadEpisode = onDownloadEpisode,
                    infoColumns = 1,
                    showCastActions = true
                )
            }
        }
    }
}

@Composable
private fun EmptyPlaybackMessage() {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.LiveTv,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "当前视频没有可用播放源。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun playbackSubtitle(
    currentSource: String?,
    episodeCount: Int
): String {
    if (episodeCount <= 0) return "当前视频没有可用播放源"
    val source = currentSource?.takeIf { it.isNotBlank() }
    return listOfNotNull(source, "$episodeCount 集可播放").joinToString(" · ")
}
