package com.icinema.pages.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.icinema.pages.widgets.*
import com.icinema.ui.theme.ICinemaDesign

/** Player-only presentation. The transparent left 60% keeps the video visible. */
@Composable
internal fun PlayerEpisodePanel(
    items: List<EpisodeItemUi>,
    contextKey: String,
    currentId: String?,
    browseState: EpisodeBrowseState,
    onBrowseChange: (EpisodeBrowseState) -> Unit,
    isFullscreen: Boolean,
    onDismiss: () -> Unit,
    onPlay: (EpisodeTarget) -> Unit
) {
    val transition = remember { MutableTransitionState(false) }
    var closing by remember { mutableStateOf(false) }
    var pendingTarget by remember { mutableStateOf<EpisodeTarget?>(null) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestPlay by rememberUpdatedState(onPlay)
    val closeFocus = remember { FocusRequester() }
    fun close(target: EpisodeTarget? = null) {
        if (closing) return
        pendingTarget = target
        closing = true
        transition.targetState = false
    }
    LaunchedEffect(Unit) { transition.targetState = true }
    LaunchedEffect(closing, transition.isIdle, transition.currentState) {
        if (closing && transition.isIdle && !transition.currentState) {
            pendingTarget?.let { latestPlay(it) } ?: latestDismiss()
        }
    }

    Dialog(onDismissRequest = { close() }, properties = DialogProperties(
        // In Compose 1.7, false measures against Configuration.screenHeightDp and
        // writes that inset height back to the window. Let the full-size window
        // provide the constraints instead; PlayerSidePanelWindow owns its size.
        usePlatformDefaultWidth = true, decorFitsSystemWindows = false
    )) {
        PlayerSidePanelWindow(isFullscreen)
        val overlay = ICinemaDesign.playerOverlay
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = "关闭选集" }
                .clickable(interactionSource = null, indication = null, role = Role.Button) { close() })
            AnimatedVisibility(
                visibleState = transition,
                modifier = Modifier.align(AbsoluteAlignment.CenterRight).fillMaxHeight().fillMaxWidth(.4f),
                enter = slideInHorizontally(tween(240)) { it },
                exit = slideOutHorizontally(tween(180)) { it }
            ) {
                Column(Modifier.fillMaxSize()
                    .clip(AbsoluteRoundedCornerShape(topLeft = 20.dp, bottomLeft = 20.dp))
                    .background(overlay.panel)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = "全部选集"; isTraversalGroup = true }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Right))
                    .padding(horizontal = ICinemaDesign.spacing.md)) {
                    LaunchedEffect(Unit) { closeFocus.requestFocus() }
                    Row(Modifier.fillMaxWidth().padding(vertical = ICinemaDesign.spacing.xs),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("全部选集", Modifier.weight(1f).semantics { heading() },
                            color = overlay.content, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { close() }, modifier = Modifier.size(48.dp).focusRequester(closeFocus)) {
                            Icon(Icons.Default.Close, contentDescription = "关闭选集",
                                modifier = Modifier.size(ICinemaDesign.sizes.iconSmall), tint = overlay.secondaryContent)
                        }
                    }
                    PlayerEpisodeContent(items, contextKey, currentId, browseState, onBrowseChange,
                        onPlay = { close(it) }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun PlayerEpisodeContent(
    items: List<EpisodeItemUi>,
    contextKey: String,
    currentId: String?,
    browseState: EpisodeBrowseState,
    onBrowseChange: (EpisodeBrowseState) -> Unit,
    onPlay: (EpisodeTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val overlay = ICinemaDesign.playerOverlay
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val dense = isDenseEpisodeLayout(items.map { it.title })
        val numberStyle = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
        val textMeasurer = rememberTextMeasurer()
        val digits = remember(items) {
            items.maxOfOrNull { denseEpisodeLabel(it.title, it.target.episodeIndex).length } ?: 1
        }
        // Include the current-episode icon so large numbers/font sizes don't truncate.
        val numberWidth = with(density) {
            textMeasurer.measure("8".repeat(digits), style = numberStyle, maxLines = 1).size.width.toDp()
        }
        val cellWidth = maxOf(56.dp, numberWidth + 36.dp)
        val columns = if (dense) ((maxWidth.value + 8) / (cellWidth.value + 8)).toInt().coerceIn(1, 4) else 1
        val ids = remember(items) { items.map { it.id } }
        val paging = rememberEpisodePagerState(contextKey, ids, currentId, browseState, onBrowseChange, columns)
        Column(Modifier.fillMaxSize()) {
            if (paging.relocated) {
                Text("剧集已更新，已回到有效剧集", color = overlay.secondaryContent,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            val rangeCount = episodeRangeCount(items.size)
            if (rangeCount > 1) {
                val range = paging.pager.currentPage
                val rangeList = rememberLazyListState(initialFirstVisibleItemIndex = range)
                LaunchedEffect(range, rangeCount) {
                    val layout = rangeList.layoutInfo
                    val tab = layout.visibleItemsInfo.firstOrNull { it.index == range }
                    if (tab == null || tab.offset < layout.viewportStartOffset ||
                        tab.offset + tab.size > layout.viewportEndOffset
                    ) rangeList.animateScrollToItem(range)
                }
                LazyRow(state = rangeList, modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.md)) {
                    items(rangeCount, key = { it }) { page ->
                        val bounds = episodeRangeBounds(page, items.size)
                        val selected = page == range
                        Column(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                            .selectable(selected, role = Role.Tab, onClick = { paging.navigate(page, null) }),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween) {
                            Text("${bounds.first + 1}–${bounds.last + 1}",
                                Modifier.padding(vertical = ICinemaDesign.spacing.sm),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) overlay.action else overlay.secondaryContent)
                            Box(Modifier.width(20.dp).height(3.dp).background(
                                if (selected) overlay.action else Color.Transparent, MaterialTheme.shapes.extraSmall))
                        }
                    }
                }
                HorizontalDivider(color = overlay.content.copy(alpha = .06f))
            }
            if (items.isEmpty()) {
                Text("暂无可用剧集", color = overlay.secondaryContent, modifier = Modifier.padding(vertical = 16.dp))
            } else {
                HorizontalPager(paging.pager, modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalAlignment = Alignment.Top) { page ->
                    val bounds = episodeRangeBounds(page, items.size)
                    val rows = remember(items, bounds, columns) { items.slice(bounds).chunked(columns) }
                    LazyColumn(state = paging.lists[page], modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = ICinemaDesign.spacing.sm, bottom = ICinemaDesign.spacing.md),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(rows, key = { it.first().id }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { item ->
                                    PlayerEpisodeItem(item, item.id == currentId, dense, onPlay, Modifier.weight(1f))
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerEpisodeItem(
    item: EpisodeItemUi, current: Boolean, dense: Boolean,
    onPlay: (EpisodeTarget) -> Unit, modifier: Modifier
) {
    val overlay = ICinemaDesign.playerOverlay
    Surface(
        onClick = { onPlay(item.target) },
        modifier = modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
            contentDescription = "播放${item.displayTitle}"
            selected = current
            if (current) stateDescription = "当前剧集"
        },
        shape = MaterialTheme.shapes.extraSmall,
        color = (if (current) overlay.action.copy(alpha = .14f) else overlay.content.copy(alpha = .04f))
            .compositeOver(overlay.panel),
        contentColor = if (current) overlay.action else overlay.panelContent,
        border = if (current) BorderStroke(1.dp, overlay.action.copy(alpha = .55f)) else null
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = if (dense) Arrangement.Center else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically) {
            if (current) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(if (dense) denseEpisodeLabel(item.title, item.target.episodeIndex) else item.displayTitle,
                modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                    fontFeatureSettings = if (dense) "tnum" else null),
                maxLines = if (dense) 1 else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
