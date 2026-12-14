package com.icinema.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// All roles supported by the installed Material3 version are explicit. Tertiary
// deliberately shares the neutral secondary family, not a second accent palette.
internal val ICinemaLightColorScheme = lightColorScheme(
    primary = Color(0xFFA84218),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF8E4D6),
    onPrimaryContainer = Color(0xFF793311),
    inversePrimary = Color(0xFFFFB38A),
    secondary = Color(0xFF655C53),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECE5DA),
    onSecondaryContainer = Color(0xFF302A24),
    tertiary = Color(0xFF655C53),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECE5DA),
    onTertiaryContainer = Color(0xFF302A24),
    background = Color(0xFFF7F5F0),
    onBackground = Color(0xFF242321),
    surface = Color(0xFFF7F5F0),
    onSurface = Color(0xFF242321),
    surfaceVariant = Color(0xFFE2DDD4),
    onSurfaceVariant = Color(0xFF65615B),
    surfaceTint = Color(0xFFA84218),
    inverseSurface = Color(0xFF33312F),
    inverseOnSurface = Color(0xFFF1F0EC),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF847B70),
    outlineVariant = Color(0xFFD9D3C9),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE2DDD4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1EEE8),
    surfaceContainer = Color(0xFFEFEAE2),
    surfaceContainerHigh = Color(0xFFE8E3DA),
    surfaceContainerHighest = Color(0xFFE2DDD4)
)

internal val ICinemaDarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFB38A),
    onPrimary = Color(0xFF2E160B),
    primaryContainer = Color(0xFF51301F),
    onPrimaryContainer = Color(0xFFFFDCC7),
    inversePrimary = Color(0xFFA84218),
    secondary = Color(0xFFC9BEB1),
    onSecondary = Color(0xFF302A24),
    secondaryContainer = Color(0xFF39322C),
    onSecondaryContainer = Color(0xFFEBE1D5),
    tertiary = Color(0xFFC9BEB1),
    onTertiary = Color(0xFF302A24),
    tertiaryContainer = Color(0xFF39322C),
    onTertiaryContainer = Color(0xFFEBE1D5),
    background = Color(0xFF111214),
    onBackground = Color(0xFFF1F0EC),
    surface = Color(0xFF111214),
    onSurface = Color(0xFFF1F0EC),
    surfaceVariant = Color(0xFF33312F),
    onSurfaceVariant = Color(0xFFBBB7AF),
    surfaceTint = Color(0xFFFFB38A),
    inverseSurface = Color(0xFFF1F0EC),
    inverseOnSurface = Color(0xFF242321),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFFA29A8E),
    outlineVariant = Color(0xFF393A3D),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF33312F),
    surfaceDim = Color(0xFF111214),
    surfaceContainerLowest = Color(0xFF0C0D0F),
    surfaceContainerLow = Color(0xFF191A1D),
    surfaceContainer = Color(0xFF222326),
    surfaceContainerHigh = Color(0xFF2B2B2E),
    surfaceContainerHighest = Color(0xFF33312F)
)

@Immutable
data class ICinemaStatusColors(
    val warningContainer: Color,
    val onWarningContainer: Color
)

internal val ICinemaLightStatusColors = ICinemaStatusColors(
    warningContainer = Color(0xFFFFF0D8),
    onWarningContainer = Color(0xFF8A4B00)
)

internal val ICinemaDarkStatusColors = ICinemaStatusColors(
    warningContainer = Color(0xFF3B2C15),
    onWarningContainer = Color(0xFFFFD18A)
)
