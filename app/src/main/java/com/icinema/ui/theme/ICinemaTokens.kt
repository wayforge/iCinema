package com.icinema.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor

@Immutable
data class ICinemaSpacing(
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val pageCompact: Dp = 20.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
    val xxl: Dp = 48.dp
)

@Immutable
data class ICinemaSizes(
    val touchMin: Dp = 48.dp,
    val primaryButtonMin: Dp = 56.dp,
    val iconSmall: Dp = 20.dp,
    val icon: Dp = 24.dp,
    val iconPlay: Dp = 32.dp,
    val posterMin: Dp = 104.dp,
    val topBarMin: Dp = 64.dp,
    val progressTrack: Dp = 4.dp,
    val contentMax: Dp = 1200.dp,
    val readingMax: Dp = 680.dp,
    val posterLargeTextMin: Dp = 140.dp,
    val posterExtraLargeTextMin: Dp = 180.dp
)

/** Read through MaterialTheme.shapes: chip / poster / media+button / group / sheet. */
internal val ICinemaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Immutable
data class ICinemaMotion(
    val feedbackMillis: Int = 120,
    val enterMillis: Int = 180,
    val exitMillis: Int = 120,
    val expandMillis: Int = 220
) {
    fun withReducedMotion(reducedMotion: Boolean): ICinemaMotion =
        if (reducedMotion) ICinemaMotion(0, 0, 0, 0) else this
}

internal val DefaultICinemaSpacing = ICinemaSpacing()
internal val DefaultICinemaSizes = ICinemaSizes()
internal val DefaultICinemaMotion = ICinemaMotion()

/** [availableWidth] is the window width in dp AFTER external safe-area insets. */
fun pageGutter(availableWidth: Dp): Dp {
    require(availableWidth.value.isFinite() && availableWidth.value >= 0f)
    return when {
        availableWidth < 360.dp -> DefaultICinemaSpacing.md
        availableWidth < 600.dp -> DefaultICinemaSpacing.pageCompact
        availableWidth < 840.dp -> DefaultICinemaSpacing.lg
        else -> DefaultICinemaSpacing.xl
    }
}

/** Centers page content within its maximum width, retaining the normal minimum gutter. */
fun pageContentPadding(availableWidth: Dp): Dp =
    maxOf(pageGutter(availableWidth), (availableWidth - DefaultICinemaSizes.contentMax) / 2)

/**
 * Pass width AFTER external insets but BEFORE page padding. This function subtracts
 * [gutter] on both sides exactly once and caps content at 1200dp. Never pass pixels
 * or an already gutter-padded width. Unbounded/unspecified constraints are rejected.
 */
fun posterColumnCount(
    availableWidth: Dp,
    gutter: Dp = pageGutter(availableWidth),
    fontScale: Float = 1f,
    gap: Dp = DefaultICinemaSpacing.sm
): Int {
    require(availableWidth.value.isFinite() && availableWidth.value >= 0f)
    require(gutter.value.isFinite() && gutter.value >= 0f)
    require(gap.value.isFinite() && gap.value >= 0f)
    require(fontScale.isFinite() && fontScale > 0f)
    val sizes = DefaultICinemaSizes
    val minWidth = when {
        fontScale >= 1.8f -> sizes.posterExtraLargeTextMin
        fontScale >= 1.3f -> sizes.posterLargeTextMin
        else -> sizes.posterMin
    }
    val contentWidth = (availableWidth.value.toDouble() - 2.0 * gutter.value)
        .coerceIn(0.0, sizes.contentMax.value.toDouble())
    return floor((contentWidth + gap.value) / (minWidth.value + gap.value))
        .toInt().coerceAtLeast(1)
}
