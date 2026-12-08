package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import com.icinema.domain.model.PlayableEpisode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.Video
import com.icinema.pages.cleanHtmlContent
import com.icinema.pages.widgets.PosterArt

@Composable
internal fun DetailHeroSection(
    video: Video,
    currentSource: String?,
    selectedEpisode: PlayableEpisode?,
    hasPlaybackHistory: Boolean,
    onOpenCurrentEpisode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canPlay = selectedEpisode != null && currentSource != null
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PosterArt(video.picThumb?.takeIf { it.isNotBlank() } ?: video.pic,
                Modifier.width(96.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(video.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(video.year?.takeIf { it.isNotBlank() }, video.area?.takeIf { it.isNotBlank() },
                        video.typeName?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                video.total?.takeIf { it > 0 }?.let {
                    Text("共 $it 集", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (canPlay) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                        Text("可播放", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            }
        }
        }
        Button(onClick = onOpenCurrentEpisode, enabled = canPlay,
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Text(if (!canPlay) "暂无可用片源" else if (hasPlaybackHistory) "继续播放" else "立即播放",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
            if (canPlay) {
                Text(selectedEpisode.title, modifier = Modifier.weight(1f).padding(start = 16.dp),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun DetailDescription(video: Video, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(video.id) { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("剧情简介")
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起简介" else "展开简介") }
        }
        Text(video.content?.cleanHtmlContent().orEmpty().ifBlank { "暂无简介" },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        if (expanded) {
            listOfNotNull(video.director?.takeIf { it.isNotBlank() }?.let { "导演：$it" },
                video.actor?.takeIf { it.isNotBlank() }?.let { "主演：$it" }).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
