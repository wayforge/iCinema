package com.icinema.pages.player

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.icinema.pages.widgets.playbackMarkerTime
import com.icinema.ui.theme.ICinemaDesign
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerMarkerTools(
    chrome: PlayerChromeUi,
    canSave: Boolean,
    onIntent: (PlayerContract.UiIntent) -> Unit
) {
    val overlay = ICinemaDesign.playerOverlay
    val durationMs = chrome.markerDurationMs.coerceAtLeast(1L)
    val duration = durationMs / 1_000f
    var range by remember(chrome.markerEditing, chrome.video?.id, chrome.currentEpisode) {
        val start = (chrome.playbackMarkers.introEndMs ?: 0L).coerceIn(0L, durationMs)
        val end = (chrome.playbackMarkers.outroStartMs ?: durationMs).coerceIn(0L, durationMs)
        mutableStateOf(if (start < end) start / 1_000f..end / 1_000f else 0f..duration)
    }
    val startMs = (range.start * 1_000.0).roundToLong().coerceIn(0L, durationMs)
    val endMs = (range.endInclusive * 1_000.0).roundToLong().coerceIn(0L, durationMs)
    val startInteraction = remember { MutableInteractionSource() }
    val endInteraction = remember { MutableInteractionSource() }
    val startFocused by startInteraction.collectIsFocusedAsState()
    val endFocused by endInteraction.collectIsFocusedAsState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val colors = SliderDefaults.colors(thumbColor = overlay.action, activeTrackColor = overlay.action,
        inactiveTrackColor = overlay.track.copy(alpha = .5f))

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("片头结束  ${if (startMs == 0L) "未设置" else playbackMarkerTime(startMs)}",
                color = overlay.content, style = MaterialTheme.typography.labelMedium)
            Text("片尾开始  ${if (endMs == durationMs) "未设置" else playbackMarkerTime(endMs)}",
                color = overlay.content, style = MaterialTheme.typography.labelMedium)
        }
        RangeSlider(
            value = range,
            onValueChange = { next ->
                val position = if (next.start != range.start) next.start else next.endInclusive
                range = next
                onIntent(PlayerContract.UiIntent.PreviewPlaybackMarker((position * 1_000.0).roundToLong()))
            },
            valueRange = 0f..duration,
            enabled = !chrome.markerSaving,
            colors = colors,
            startInteractionSource = startInteraction,
            endInteractionSource = endInteraction,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).onPreviewKeyEvent { event ->
                val delta = when (event.key) {
                    Key.DirectionLeft -> if (rtl) 1f else -1f
                    Key.DirectionRight -> if (rtl) -1f else 1f
                    Key.DirectionUp -> 1f
                    Key.DirectionDown -> -1f
                    else -> return@onPreviewKeyEvent false
                }
                if (chrome.markerSaving || (!startFocused && !endFocused)) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    val position = if (startFocused) (range.start + delta).coerceIn(0f, (range.endInclusive - .001f).coerceAtLeast(0f))
                        else (range.endInclusive + delta).coerceIn((range.start + .001f).coerceAtMost(duration), duration)
                    range = if (startFocused) position..range.endInclusive else range.start..position
                    onIntent(PlayerContract.UiIntent.PreviewPlaybackMarker((position * 1_000.0).roundToLong()))
                }
                true
            },
            startThumb = {
                SliderDefaults.Thumb(startInteraction, colors = colors, enabled = !chrome.markerSaving,
                    modifier = Modifier.semantics { contentDescription = "片头结束时间" })
            },
            endThumb = {
                SliderDefaults.Thumb(endInteraction, colors = colors, enabled = !chrome.markerSaving,
                    modifier = Modifier.semantics { contentDescription = "片尾开始时间" })
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("00:00", color = overlay.secondaryContent, style = MaterialTheme.typography.labelSmall)
            Text(playbackMarkerTime(durationMs), color = overlay.secondaryContent, style = MaterialTheme.typography.labelSmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { range = 0f..duration }, enabled = !chrome.markerSaving,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = overlay.secondaryContent)) { Text("清除设定") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { onIntent(PlayerContract.UiIntent.SavePlaybackMarkerRange(startMs, endMs)) },
                enabled = canSave && startMs < endMs,
                modifier = Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(containerColor = overlay.action, contentColor = overlay.onAction)) {
                Text(if (chrome.markerSaving) "保存中…" else "保存")
            }
        }
    }
}
