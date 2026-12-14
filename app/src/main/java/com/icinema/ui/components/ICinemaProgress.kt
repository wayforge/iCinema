package com.icinema.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.icinema.ui.theme.ICinemaDesign

/** null/non-finite is unknown: no invented 0% and no endlessly animated indicator. */
@Composable
fun ICinemaProgress(progress: Float?, statusLabel: String? = null, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xxs)) {
        if (progress != null && progress.isFinite()) LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(ICinemaDesign.sizes.progressTrack),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        if (statusLabel != null) Text(statusLabel, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Native adjustable semantics; business time conversion and playback remain at the call site. */
@Composable
fun ICinemaTimeline(
    progress: Float?,
    onProgressChange: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onProgressChangeFinished: (() -> Unit)? = null
) {
    require(label.isNotBlank()) { "A timeline needs an accessible name" }
    if (progress == null || !progress.isFinite()) {
        ICinemaProgress(null, label, modifier)
    } else {
        Slider(value = progress.coerceIn(0f, 1f), onValueChange = onProgressChange,
            enabled = enabled, onValueChangeFinished = onProgressChangeFinished,
            modifier = modifier.heightIn(min = ICinemaDesign.sizes.touchMin).semantics { contentDescription = label })
    }
}
