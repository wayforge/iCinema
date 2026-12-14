package com.icinema.pages.home.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.ui.components.ICinemaPoster
import com.icinema.ui.components.ICinemaProgress
import com.icinema.ui.components.ICinemaSectionHeader
import com.icinema.ui.theme.ICinemaDesign

@Composable
internal fun ResumeWatchingSection(
    items: List<WatchHistoryItem>,
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onOpenHistory: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
        ICinemaSectionHeader("继续观看", "全部历史", onOpenHistory)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = if (items.size == 1) maxWidth else minOf(320.dp, maxWidth - ICinemaDesign.spacing.md)
            val largeText = LocalDensity.current.fontScale >= 1.8f
            LazyRow(horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm)) {
                items(items, key = { it.id }) { item ->
                    Surface(
                        onClick = { onContinueWatchingClick(item.videoId, item.sourceKey, item.episodeIndex) },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.width(cardWidth)
                    ) {
                        Row(Modifier.padding(ICinemaDesign.spacing.sm),
                            horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (!largeText) ICinemaPoster(item.videoPic, "", Modifier.width(68.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                                if (largeText) ICinemaPoster(item.videoPic, "", Modifier.width(68.dp))
                                Text(item.videoName, style = MaterialTheme.typography.titleMedium)
                                Text(item.episodeTitle, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val progress = if (item.durationMs > 0) item.progress else null
                                ICinemaProgress(progress, when {
                                    item.completed -> "已看完"
                                    progress != null -> "已看 ${(progress * 100).toInt()}%"
                                    else -> "继续观看"
                                })
                            }
                            Surface(shape = MaterialTheme.shapes.extraLarge,
                                color = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary) {
                                Icon(Icons.Filled.PlayArrow, null,
                                    Modifier.padding(ICinemaDesign.spacing.xs).size(ICinemaDesign.sizes.icon))
                            }
                        }
                    }
                }
            }
        }
    }
}
