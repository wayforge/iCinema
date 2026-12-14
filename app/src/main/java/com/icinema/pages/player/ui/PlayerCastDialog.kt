package com.icinema.pages.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.icinema.cast.CastDevice
import com.icinema.cast.CastState
import com.icinema.ui.theme.ICinemaDesign

/** Compact player presentation; discovery, connection and playback stay in the existing flow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerCastDialog(
    state: CastState,
    mediaLabel: String,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectDevice: (String) -> Unit,
    onStopCasting: () -> Unit
) {
    val overlay = ICinemaDesign.playerOverlay
    val spacing = ICinemaDesign.spacing
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * .9f
    // An established connection remains visible even when a new discovery misses it.
    val devices = remember(state.devices, state.connectedDevice) {
        (listOfNotNull(state.connectedDevice) + state.devices).distinctBy { it.id }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(max = maxHeight),
            shape = MaterialTheme.shapes.extraLarge,
            color = overlay.panel,
            contentColor = overlay.panelContent
        ) {
            Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Text("选择投屏设备", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    if (mediaLabel.isNotBlank()) {
                        Text(mediaLabel, style = MaterialTheme.typography.bodySmall,
                            color = overlay.secondaryContent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("手机与电视需连接同一 Wi-Fi", style = MaterialTheme.typography.bodySmall,
                        color = overlay.secondaryContent)
                    if (state.isSearching || state.isConnecting) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = overlay.action, strokeWidth = 2.dp)
                            Text(if (state.isConnecting) "正在连接设备…" else "正在搜索设备…",
                                style = MaterialTheme.typography.bodySmall, color = overlay.secondaryContent)
                        }
                    }
                    state.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                        Text(message, color = overlay.action, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (!state.isSearching && !state.isConnecting && devices.isEmpty()) {
                        Text("暂未发现设备，请开启电视投屏后刷新。",
                            style = MaterialTheme.typography.bodyMedium, color = overlay.secondaryContent)
                    }
                    devices.forEach { device ->
                        val connected = device.id == state.connectedDevice?.id && state.isCasting
                        PlayerCastDeviceRow(device, connected, state.isPlaying, !state.isConnecting) {
                            onSelectDevice(device.id)
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (state.connectedDevice != null) {
                        TextButton(onClick = onStopCasting,
                            colors = ButtonDefaults.textButtonColors(contentColor = overlay.secondaryContent)) {
                            Text("断开")
                        }
                    }
                    TextButton(onClick = onRefresh, enabled = !state.isSearching && !state.isConnecting,
                        colors = ButtonDefaults.textButtonColors(contentColor = overlay.secondaryContent,
                            disabledContentColor = overlay.secondaryContent.copy(alpha = .45f))) {
                        Text(if (state.isSearching) "搜索中" else "刷新")
                    }
                    TextButton(onClick = onDismiss,
                        colors = ButtonDefaults.textButtonColors(contentColor = overlay.action)) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerCastDeviceRow(
    device: CastDevice,
    connected: Boolean,
    isPlaying: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val overlay = ICinemaDesign.playerOverlay
    val description = if (connected) {
        if (isPlaying) "已连接 · 播放中" else "已连接 · 已暂停"
    } else {
        listOf(device.manufacturer, device.modelName, "点按连接")
            .filter { it.isNotBlank() }.joinToString(" · ")
    }
    Surface(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics { selected = connected; role = Role.Button },
        shape = MaterialTheme.shapes.small,
        color = (if (connected) overlay.action.copy(alpha = .1f) else overlay.content.copy(alpha = .04f))
            .compositeOver(overlay.panel),
        contentColor = overlay.panelContent,
        border = BorderStroke(1.dp, if (connected) overlay.action.copy(alpha = .55f)
            else overlay.content.copy(alpha = .12f))
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(ICinemaDesign.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm)) {
            Icon(if (connected) Icons.Default.CastConnected else Icons.Default.Cast, null,
                Modifier.size(24.dp), tint = if (connected) overlay.action else overlay.secondaryContent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(description, style = MaterialTheme.typography.bodySmall, color = overlay.secondaryContent,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                Modifier.size(20.dp), tint = overlay.secondaryContent)
        }
    }
}
