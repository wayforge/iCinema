package com.icinema.pages.widgets

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.icinema.ui.components.ICinemaPoster

/** Compatibility entry; enclosing media components supply the accessible title. */
@Composable
internal fun PosterArt(url: String?, modifier: Modifier = Modifier) {
    ICinemaPoster(imageUrl = url, titleForFallback = "", modifier = modifier)
}
