package com.icinema.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.icinema.ui.theme.ICinemaDesign

@Composable
fun ICinemaMediaRow(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    titleMaxLines: Int = Int.MAX_VALUE
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = ICinemaDesign.sizes.touchMin)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = ICinemaDesign.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm),
            verticalAlignment = Alignment.CenterVertically) {
            ICinemaPoster(imageUrl, "", Modifier.width(64.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xxs)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (progress != null) ICinemaProgress(progress)
            }
            // Nested native actions consume their own gestures and are separate semantics nodes.
            trailing?.invoke()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
