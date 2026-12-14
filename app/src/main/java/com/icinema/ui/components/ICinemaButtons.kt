package com.icinema.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.icinema.ui.theme.ICinemaDesign

enum class ICinemaButtonVariant { Standard, Compact }

@Composable
fun ICinemaPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingLabel: String? = null,
    enabled: Boolean = true,
    variant: ICinemaButtonVariant = ICinemaButtonVariant.Standard,
    loading: Boolean = false
) {
    val compact = variant == ICinemaButtonVariant.Compact
    val spacing = ICinemaDesign.spacing
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.heightIn(min = if (compact) ICinemaDesign.sizes.touchMin else ICinemaDesign.sizes.primaryButtonMin)
            .semantics { if (loading) stateDescription = "加载中" },
        // A 24dp capsule at the minimum height stays safe when multiline content grows taller.
        shape = if (compact) MaterialTheme.shapes.extraLarge else MaterialTheme.shapes.medium,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = spacing.md, vertical = if (compact) spacing.xs else spacing.sm
        ),
        colors = if (compact) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) else ButtonDefaults.buttonColors()
    ) {
        if (compact) {
            // The only emphasized area in the compact detail action is the play disc.
            Box(
                Modifier.size(30.dp).background(
                    if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    CircleShape
                ), contentAlignment = Alignment.Center
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(16.dp).clearAndSetSemantics {},
                        color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp),
                        tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.size(spacing.xs))
            val labelContent: @Composable (Modifier) -> Unit = { textModifier ->
                Text(label, modifier = textModifier,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp))
            }
            val timeContent: @Composable () -> Unit = {
                Text(supportingLabel ?: "00:00",
                    modifier = if (supportingLabel == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 18.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (LocalDensity.current.fontScale >= 1.3f) {
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                    labelContent(Modifier)
                    timeContent()
                }
            } else {
                Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically) {
                    labelContent(Modifier.weight(1f, fill = false))
                    timeContent()
                }
            }
        } else {
            // Overlaying the spinner keeps the label's measured width/height stable.
            Box(contentAlignment = Alignment.Center) {
                Column(Modifier.alpha(if (loading) 0f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    if (supportingLabel != null) Text(supportingLabel, style = MaterialTheme.typography.labelSmall)
                }
                if (loading) CircularProgressIndicator(Modifier.size(ICinemaDesign.sizes.icon).clearAndSetSemantics {},
                    color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
fun ICinemaIconAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean? = null
) {
    require(label.isNotBlank()) { "An icon action needs an accessible name" }
    IconButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.size(ICinemaDesign.sizes.touchMin)
            .semantics { selected?.let { this.selected = it } }
            .then(if (selected == true) Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape) else Modifier)
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(ICinemaDesign.sizes.icon),
            tint = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                selected == true -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            })
    }
}
