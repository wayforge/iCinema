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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.MoreTime
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.icinema.ui.theme.ICinemaDesign
import kotlinx.coroutines.flow.first

private val PlaybackSpeeds = listOf(1f, 1.25f, 1.5f, 2f)
private val PlaybackSpeedLabels = listOf("1x", "1.25x", "1.5x", "2x")

@Composable
internal fun PlayerSettingsDialog(
    chrome: PlayerChromeUi,
    isFullscreen: Boolean,
    onDismiss: () -> Unit,
    onIntent: (PlayerContract.UiIntent) -> Unit,
    onOpenAdFilter: () -> Unit,
    sourceKeys: List<String>,
    selectedSourceKey: String?,
    canEditMarkers: Boolean
) {
    val overlay = ICinemaDesign.playerOverlay
    val spacing = ICinemaDesign.spacing
    val groupColor = overlay.content.copy(alpha = .04f).compositeOver(overlay.panel)
    val canChangeSource = chrome.currentEpisode != null && chrome.downloadRepair == null
    val transition = remember { MutableTransitionState(false) }
    var closing by remember { mutableStateOf(false) }
    var afterClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestOpenAdFilter by rememberUpdatedState(onOpenAdFilter)
    val closeFocus = remember { FocusRequester() }
    fun close(action: (() -> Unit)? = null) {
        if (closing) return
        afterClose = action
        closing = true
        transition.targetState = false
    }
    LaunchedEffect(Unit) { transition.targetState = true }
    LaunchedEffect(closing, transition.isIdle, transition.currentState) {
        if (closing && transition.isIdle && !transition.currentState) {
            latestDismiss()
            afterClose?.invoke()
        }
    }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(
        usePlatformDefaultWidth = true, decorFitsSystemWindows = false
    )) {
        PlayerSidePanelWindow(isFullscreen)
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = "点击空白关闭播放设置" }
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
                    .semantics { paneTitle = "播放设置"; isTraversalGroup = true }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Right))
                    .padding(horizontal = spacing.md)
                ) {
                    LaunchedEffect(Unit) { closeFocus.requestFocus() }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("播放设置", Modifier.weight(1f).semantics { heading() },
                            color = overlay.content, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { close() },
                            modifier = Modifier.size(ICinemaDesign.sizes.touchMin).focusRequester(closeFocus)) {
                            Icon(Icons.Default.Close, "关闭播放设置", Modifier.size(ICinemaDesign.sizes.iconSmall),
                                tint = overlay.secondaryContent)
                        }
                    }
                    CompositionLocalProvider(LocalContentColor provides overlay.panelContent) {
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(spacing.sm)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                Text("播放速度", style = MaterialTheme.typography.labelLarge,
                                    color = overlay.secondaryContent, modifier = Modifier.semantics { heading() })
                                PlayerSettingsChoices(
                                    labels = PlaybackSpeedLabels,
                                    selectedIndex = PlaybackSpeeds.indexOf(chrome.playbackSpeed),
                                    enabled = !closing,
                                    equalWidth = true
                                ) {
                                    onIntent(PlayerContract.UiIntent.SetPlaybackSpeed(PlaybackSpeeds[it]))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                Text("选择线路", style = MaterialTheme.typography.labelLarge,
                                    color = overlay.secondaryContent, modifier = Modifier.semantics { heading() })
                                if (sourceKeys.isEmpty()) {
                                    Text("暂无可用线路", style = MaterialTheme.typography.bodySmall,
                                        color = overlay.secondaryContent)
                                } else {
                                    PlayerSettingsChoices(
                                        labels = sourceKeys,
                                        selectedIndex = sourceKeys.indexOf(selectedSourceKey),
                                        enabled = canChangeSource && !closing
                                    ) { index ->
                                        val key = sourceKeys[index]
                                        if (key != selectedSourceKey) onIntent(PlayerContract.UiIntent.SelectSource(key))
                                    }
                                }
                            }
                            Surface(shape = MaterialTheme.shapes.small, color = groupColor,
                                contentColor = overlay.panelContent) {
                                Column {
                                    PlayerSettingSwitch("自动连播", chrome.autoPlayNextEnabled) {
                                        onIntent(PlayerContract.UiIntent.ToggleAutoPlayNext)
                                    }
                                    HorizontalDivider(Modifier.padding(horizontal = spacing.sm),
                                        color = overlay.content.copy(alpha = .06f))
                                    PlayerSettingSwitch("手势跳转", chrome.gestureSeekEnabled) {
                                        onIntent(PlayerContract.UiIntent.ToggleGestureSeek)
                                    }
                                }
                            }
                            Surface(shape = MaterialTheme.shapes.small, color = groupColor,
                                contentColor = overlay.panelContent) {
                                Row(Modifier.fillMaxWidth().clickable(enabled = canEditMarkers && !closing, role = Role.Button) {
                                    // Pause/capture before the panel's closing animation, not after it.
                                    onIntent(PlayerContract.UiIntent.BeginMarkerEditing)
                                    close()
                                }.heightIn(min = 48.dp).padding(spacing.sm),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.MoreTime, null, Modifier.size(24.dp), tint = overlay.secondaryContent)
                                    Column(Modifier.weight(1f)) {
                                        Text("片头片尾", style = MaterialTheme.typography.bodyMedium,
                                            color = if (canEditMarkers) overlay.content else overlay.secondaryContent)
                                        Text(if (chrome.castState.isCasting || chrome.castState.isConnecting) "请在本机播放时标记"
                                            else if (!canEditMarkers) "画面准备好后可设置" else "拖选片头结束与片尾开始，一次保存",
                                            style = MaterialTheme.typography.bodySmall, color = overlay.secondaryContent)
                                    }
                                }
                            }
                            Surface(shape = MaterialTheme.shapes.small, color = groupColor,
                                contentColor = overlay.panelContent) {
                                PlayerSettingsLink("广告过滤", !closing) {
                                    close { latestOpenAdFilter() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerSettingsChoices(
    labels: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    equalWidth: Boolean = false,
    onSelect: (Int) -> Unit
) {
    val spacing = ICinemaDesign.spacing
    val density = LocalDensity.current
    val textStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
    val textMeasurer = rememberTextMeasurer()
    val rowState = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minLabelWidth = if (equalWidth) with(density) {
            labels.maxOfOrNull { textMeasurer.measure(it, style = textStyle, maxLines = 1).size.width }
                ?.toDp() ?: 0.dp
        } + spacing.sm * 2 else 0.dp
        val cellWidth = maxOf(ICinemaDesign.sizes.touchMin, minLabelWidth,
            (maxWidth - spacing.xs * (labels.size - 1).coerceAtLeast(0)) / labels.size.coerceAtLeast(1))
        LaunchedEffect(selectedIndex, labels, maxWidth, density.fontScale) {
            if (selectedIndex !in labels.indices) return@LaunchedEffect
            val layout = snapshotFlow { rowState.layoutInfo }.first {
                it.totalItemsCount == labels.size && it.visibleItemsInfo.isNotEmpty()
            }
            val item = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
            if (item == null || item.offset < layout.viewportStartOffset ||
                item.offset + item.size > layout.viewportEndOffset
            ) rowState.animateScrollToItem(selectedIndex)
        }
        LazyRow(
            state = rowState,
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            itemsIndexed(labels) { index, label ->
                PlayerSettingsChoice(label, index == selectedIndex, enabled,
                    modifier = if (equalWidth) Modifier.width(cellWidth) else Modifier) { onSelect(index) }
            }
        }
    }
}

@Composable
private fun PlayerSettingsChoice(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val overlay = ICinemaDesign.playerOverlay
    Surface(
        modifier = modifier.widthIn(min = ICinemaDesign.sizes.touchMin),
        shape = MaterialTheme.shapes.extraSmall,
        color = (if (selected) overlay.action.copy(alpha = .14f) else overlay.content.copy(alpha = .04f))
            .compositeOver(overlay.panel),
        contentColor = (if (selected) overlay.action else overlay.panelContent).let {
            if (enabled) it else it.copy(alpha = .45f)
        },
        border = BorderStroke(1.dp, if (selected) overlay.action.copy(alpha = .55f)
            else overlay.content.copy(alpha = .12f))
    ) {
        Box(
            Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .heightIn(min = ICinemaDesign.sizes.touchMin)
                .padding(horizontal = ICinemaDesign.spacing.sm, vertical = ICinemaDesign.spacing.sm),
            contentAlignment = Alignment.Center
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
            if (selected) Box(Modifier.align(Alignment.BottomCenter).offset(y = 4.dp)
                .width(16.dp).height(2.dp).background(overlay.action, MaterialTheme.shapes.extraSmall))
        }
    }
}

@Composable
private fun PlayerSettingSwitch(label: String, checked: Boolean, onToggle: () -> Unit) {
    val overlay = ICinemaDesign.playerOverlay
    Row(
        Modifier.fillMaxWidth().heightIn(min = ICinemaDesign.sizes.touchMin)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = ICinemaDesign.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedThumbColor = overlay.onAction,
            checkedTrackColor = overlay.action,
            checkedBorderColor = overlay.action,
            uncheckedThumbColor = overlay.secondaryContent,
            uncheckedTrackColor = overlay.panel,
            uncheckedBorderColor = overlay.track
        ))
    }
}

@Composable
private fun PlayerSettingsLink(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val overlay = ICinemaDesign.playerOverlay
    val contentColor = if (enabled) overlay.panelContent else overlay.secondaryContent.copy(alpha = .45f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = ICinemaDesign.sizes.touchMin)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ICinemaDesign.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = contentColor)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            modifier = Modifier.size(ICinemaDesign.sizes.iconSmall),
            tint = if (enabled) overlay.secondaryContent else contentColor)
    }
}
