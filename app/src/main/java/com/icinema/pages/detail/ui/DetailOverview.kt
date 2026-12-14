package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.cleanHtmlContent
import com.icinema.ui.components.ICinemaButtonVariant
import com.icinema.ui.components.ICinemaPoster
import com.icinema.ui.components.ICinemaPrimaryButton
import com.icinema.ui.components.ICinemaSectionHeader

@Composable
internal fun DetailHeroSection(
    video: Video,
    currentSource: String?,
    selectedEpisode: PlayableEpisode?,
    onOpenCurrentEpisode: () -> Unit,
    modifier: Modifier = Modifier,
    history: WatchHistoryItem? = null
) {
    val canPlay = selectedEpisode != null && currentSource != null
    val matchingHistory = history?.takeIf {
        it.videoId == video.id && it.sourceKey == currentSource && it.episodeIndex == selectedEpisode?.index
    }
    val resumePosition = matchingHistory?.takeUnless { it.completed }?.positionMs?.takeIf { it > 0L }
    val isNextAfterCompletion = history?.completed == true && history.videoId == video.id &&
        history.sourceKey == currentSource && video.playSources.firstOrNull { it.key == currentSource }
            ?.episodes?.firstOrNull { it.index > history.episodeIndex }?.index == selectedEpisode?.index
    val label = when {
        !canPlay -> "暂无可用片源"
        matchingHistory?.completed == true -> "已看完 · ${selectedEpisode.title}"
        resumePosition != null -> "续播${selectedEpisode.title}"
        isNextAfterCompletion -> "播放${selectedEpisode.title}"
        else -> "立即播放"
    }
    val time = resumePosition?.let {
        val seconds = it / 1000
        "%02d:%02d".format(seconds / 60, seconds % 60)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.8f
        val info: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(video.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(video.year?.takeIf(String::isNotBlank), video.area?.takeIf(String::isNotBlank),
                    video.typeName?.takeIf(String::isNotBlank)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(video.total?.takeIf { it > 0 }?.let { "共 $it 集" } ?: "影片详情",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ICinemaPrimaryButton(label, onOpenCurrentEpisode, enabled = canPlay,
                    supportingLabel = time, variant = ICinemaButtonVariant.Compact,
                    modifier = Modifier.fillMaxWidth())
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ICinemaPoster(video.picThumb?.takeIf(String::isNotBlank) ?: video.pic, "",
                    Modifier.size(96.dp, 144.dp))
                info()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ICinemaPoster(video.picThumb?.takeIf(String::isNotBlank) ?: video.pic, "",
                    Modifier.size(96.dp, 144.dp))
                Box(Modifier.weight(1f)) { info() }
            }
        }
    }
}

@Composable
internal fun DetailDescription(video: Video, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(video.id) { mutableStateOf(false) }
    val synopsis = video.content?.cleanHtmlContent().orEmpty().ifBlank { "暂无简介" }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ICinemaSectionHeader("剧情简介", "展开简介", { expanded = true })
        Text(synopsis, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (expanded) {
        AlertDialog(onDismissRequest = { expanded = false }, title = { Text("剧情简介") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(synopsis)
                    video.director?.takeIf(String::isNotBlank)?.let { Text("导演：$it") }
                    video.actor?.takeIf(String::isNotBlank)?.let { Text("主演：$it") }
                }
            }, confirmButton = { TextButton(onClick = { expanded = false }) { Text("关闭简介") } })
    }
}
