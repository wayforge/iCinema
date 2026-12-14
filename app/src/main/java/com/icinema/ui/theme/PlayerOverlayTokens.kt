package com.icinema.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Fixed-dark video controls, episode panel and player cast/settings dialogs. */
@Immutable
data class PlayerOverlayTokens(
    val canvas: Color,
    val content: Color,
    val secondaryContent: Color,
    val action: Color,
    val onAction: Color,
    val panel: Color,
    val panelContent: Color,
    val track: Color,
    val bufferedTrack: Color,
    val controlScrim: Color,
    val adTrack: Color = Color(0xFFC5AAFF),
    val cachedTrack: Color = Color(0xFFD2D5DA)
)

internal val ICinemaPlayerOverlayTokens = PlayerOverlayTokens(
    canvas = Color(0xFF000000),
    content = Color(0xFFFFFFFF),
    secondaryContent = Color(0xFFBBB7AF),
    action = Color(0xFFFFB38A),
    onAction = Color(0xFF2E160B),
    panel = Color(0xFF191A1D),
    panelContent = Color(0xFFF1F0EC),
    track = Color(0xFF8F949C),
    bufferedTrack = Color(0xFF85C9E8),
    // At least 64% for white text; 72% also protects secondary text and track
    // against pure white video. Text must not enter a gradient's transparent end.
    controlScrim = Color.Black.copy(alpha = 0.72f)
)
