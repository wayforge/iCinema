package com.icinema.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.icinema.ui.theme.ICinemaDesign

/** Owns scrolling only inside its allocated area, so short sheets still expose the action. */
@Composable
fun ICinemaEmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    require((actionLabel == null) == (onAction == null)) { "Action label and callback must be supplied together" }
    BoxWithConstraints(modifier) {
        val minimumHeight = if (constraints.hasBoundedHeight) maxHeight else 0.dp
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .heightIn(min = minimumHeight).padding(ICinemaDesign.spacing.pageCompact),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm, Alignment.CenterVertically)) {
            Icon(icon, null, Modifier.size(ICinemaDesign.sizes.touchMin), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actionLabel != null && onAction != null) ICinemaPrimaryButton(actionLabel, onAction, enabled = enabled)
        }
    }
}
