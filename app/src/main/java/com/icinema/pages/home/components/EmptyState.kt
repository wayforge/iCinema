package com.icinema.pages.home.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.icinema.ui.components.ICinemaEmptyState
import com.icinema.ui.components.ICinemaStatusKind
import com.icinema.ui.components.ICinemaStatusMessage

@Composable
internal fun SimpleErrorState(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    ICinemaStatusMessage(ICinemaStatusKind.Error, message,
        actionLabel = onRetry?.let { "重试" }, onAction = onRetry, modifier = modifier)
}

@Composable
internal fun SimpleEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    ICinemaEmptyState(Icons.Outlined.Search, title, subtitle, modifier)
}
