package com.icinema.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalICinemaSpacing = staticCompositionLocalOf { DefaultICinemaSpacing }
internal val LocalICinemaSizes = staticCompositionLocalOf { DefaultICinemaSizes }
internal val LocalICinemaMotion = staticCompositionLocalOf { DefaultICinemaMotion }
internal val LocalICinemaStatusColors = staticCompositionLocalOf { ICinemaLightStatusColors }
internal val LocalPlayerOverlay = staticCompositionLocalOf { ICinemaPlayerOverlayTokens }

/** Product roles not already represented by MaterialTheme's colors/type/shapes. */
object ICinemaDesign {
    val spacing: ICinemaSpacing
        @Composable @ReadOnlyComposable get() = LocalICinemaSpacing.current
    val sizes: ICinemaSizes
        @Composable @ReadOnlyComposable get() = LocalICinemaSizes.current
    val motion: ICinemaMotion
        @Composable @ReadOnlyComposable get() = LocalICinemaMotion.current
    val statusColors: ICinemaStatusColors
        @Composable @ReadOnlyComposable get() = LocalICinemaStatusColors.current
    val playerOverlay: PlayerOverlayTokens
        @Composable @ReadOnlyComposable get() = LocalPlayerOverlay.current
}
