package com.icinema.pages.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.icinema.ui.components.ICinemaEmptyState
import com.icinema.ui.components.ICinemaMediaRow
import com.icinema.ui.components.ICinemaTopBar

/** Compatibility entries; new pages should import ui.components directly. */
@Composable
fun LibraryTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    // Legacy Material Scaffolds expect the top bar to own its insets, as TopAppBar did.
    // New ICinemaScaffold callers use ICinemaTopBar directly; the scaffold owns them there.
    ICinemaTopBar(title = title, onBack = onBack, actions = actions,
        modifier = Modifier.background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
}

@Composable
fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    ICinemaEmptyState(icon, title, subtitle, modifier.fillMaxSize(),
        actionLabel = if (onRetry != null) "重试" else null, onAction = onRetry)
}

@Composable
fun LibraryMediaRow(
    imageUrl: String?,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    ICinemaMediaRow(title, subtitle, imageUrl, onClick, modifier, progress, trailing)
}
