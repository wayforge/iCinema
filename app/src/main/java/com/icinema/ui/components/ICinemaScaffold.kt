package com.icinema.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Owns system insets. Apply the supplied padding once; do not add system-bar padding to content. */
@Composable
fun ICinemaScaffold(
    modifier: Modifier = Modifier,
    topBar: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    status: (@Composable () -> Unit)? = null,
    snackbar: @Composable () -> Unit = {},
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = contentWindowInsets,
        topBar = {
            if (topBar != null || status != null) {
                Column(Modifier.windowInsetsPadding(contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                    topBar?.invoke()
                    status?.invoke()
                }
            }
        },
        bottomBar = {
            if (bottomBar != null) Column(Modifier.windowInsetsPadding(
                contentWindowInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
            )) { bottomBar() }
        },
        snackbarHost = snackbar,
        content = content
    )
}
