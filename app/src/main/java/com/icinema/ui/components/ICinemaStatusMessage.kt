package com.icinema.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.icinema.ui.theme.ICinemaDesign

enum class ICinemaStatusKind { Info, Offline, Cached, Error, Warning }

@Composable
fun ICinemaStatusMessage(
    kind: ICinemaStatusKind,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    require((actionLabel == null) == (onAction == null)) { "Action label and callback must be supplied together" }
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (kind) {
        ICinemaStatusKind.Error -> colors.errorContainer to colors.onErrorContainer
        ICinemaStatusKind.Warning -> ICinemaDesign.statusColors.warningContainer to ICinemaDesign.statusColors.onWarningContainer
        ICinemaStatusKind.Info, ICinemaStatusKind.Offline -> colors.secondaryContainer to colors.onSecondaryContainer
        ICinemaStatusKind.Cached -> colors.surfaceContainerHigh to colors.onSurface
    }
    val icon = when (kind) {
        ICinemaStatusKind.Info -> Icons.Outlined.Info
        ICinemaStatusKind.Offline -> Icons.Outlined.CloudOff
        ICinemaStatusKind.Cached -> Icons.Outlined.Inventory2
        ICinemaStatusKind.Error -> Icons.Outlined.ErrorOutline
        ICinemaStatusKind.Warning -> Icons.Outlined.WarningAmber
    }
    Surface(modifier = modifier.then(if (kind == ICinemaStatusKind.Error) Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
    } else Modifier), shape = MaterialTheme.shapes.medium, color = container, contentColor = content) {
        Column(Modifier.padding(ICinemaDesign.spacing.sm)) {
            Row(horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                Icon(icon, null, Modifier.size(ICinemaDesign.sizes.icon))
                Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction, enabled = enabled,
                    modifier = Modifier.heightIn(min = ICinemaDesign.sizes.touchMin),
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = content)) {
                    Text(actionLabel)
                }
            }
        }
    }
}
