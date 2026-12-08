package com.icinema.ui.theme

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Apply the app-wide edge-to-edge policy before the first Compose frame. */
fun ComponentActivity.enableICinemaEdgeToEdge() {
    enableEdgeToEdge(
        navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        window.isNavigationBarContrastEnforced = false
    }
}

// 亮黑色主题配色 - 柔和蓝色强调色
private val LightBlackPrimary = Color(0xFF82D5C3)
private val LightBlackOnPrimary = Color(0xFF000000)
private val LightBlackPrimaryContainer = Color(0xFF124F43)
private val LightBlackOnPrimaryContainer = Color(0xFFB8F2E2)

private val LightBlackSecondary = Color(0xFFB3CCC2)
private val LightBlackOnSecondary = Color(0xFF000000)
private val LightBlackSecondaryContainer = Color(0xFF304A40)
private val LightBlackOnSecondaryContainer = Color(0xFFD6E9E0)

private val LightBlackTertiary = Color(0xFFB3CCC2)
private val LightBlackOnTertiary = Color(0xFF000000)
private val LightBlackTertiaryContainer = Color(0xFF004D40)
private val LightBlackOnTertiaryContainer = Color(0xFFA7F3EC)

private val LightBlackError = Color(0xFFCF6679)
private val LightBlackOnError = Color(0xFF000000)
private val LightBlackErrorContainer = Color(0xFF93000A)
private val LightBlackOnErrorContainer = Color(0xFFFFDAD6)

private val LightBlackBackground = Color(0xFF101715)
private val LightBlackOnBackground = Color(0xFFE4ECE7)
private val LightBlackSurface = Color(0xFF151F1C)
private val LightBlackOnSurface = Color(0xFFE4ECE7)
private val LightBlackSurfaceVariant = Color(0xFF283830)
private val LightBlackOnSurfaceVariant = Color(0xFFB7C9BF)
private val LightBlackOutline = Color(0xFF82958A)
private val LightBlackOutlineVariant = Color(0xFF3B4B42)

private val LightBlackScrim = Color(0xFF000000)

private val LightBlackInverseSurface = Color(0xFFE1E1E1)
private val LightBlackInverseOnSurface = Color(0xFF1E1E1E)
private val LightBlackInversePrimary = Color(0xFF003258)

val LightBlackColorScheme = darkColorScheme(
    primary = LightBlackPrimary,
    onPrimary = LightBlackOnPrimary,
    primaryContainer = LightBlackPrimaryContainer,
    onPrimaryContainer = LightBlackOnPrimaryContainer,
    secondary = LightBlackSecondary,
    onSecondary = LightBlackOnSecondary,
    secondaryContainer = LightBlackSecondaryContainer,
    onSecondaryContainer = LightBlackOnSecondaryContainer,
    tertiary = LightBlackTertiary,
    onTertiary = LightBlackOnTertiary,
    tertiaryContainer = LightBlackTertiaryContainer,
    onTertiaryContainer = LightBlackOnTertiaryContainer,
    error = LightBlackError,
    onError = LightBlackOnError,
    errorContainer = LightBlackErrorContainer,
    onErrorContainer = LightBlackOnErrorContainer,
    background = LightBlackBackground,
    onBackground = LightBlackOnBackground,
    surface = LightBlackSurface,
    onSurface = LightBlackOnSurface,
    surfaceVariant = LightBlackSurfaceVariant,
    onSurfaceVariant = LightBlackOnSurfaceVariant,
    outline = LightBlackOutline,
    outlineVariant = LightBlackOutlineVariant,
    scrim = LightBlackScrim,
    inverseSurface = LightBlackInverseSurface,
    inverseOnSurface = LightBlackInverseOnSurface,
    inversePrimary = LightBlackInversePrimary,
    surfaceContainerLowest = Color(0xFF0C120F),
    surfaceContainerLow = Color(0xFF151F1C),
    surfaceContainer = Color(0xFF1B2621),
    surfaceContainerHigh = Color(0xFF243029),
    surfaceContainerHighest = Color(0xFF2D3932)
)

private val DayColorScheme = lightColorScheme(
    primary = Color(0xFF006B57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD0EFE3),
    onPrimaryContainer = Color(0xFF0D4F3E),
    secondary = Color(0xFF486459),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDEAE2),
    onSecondaryContainer = Color(0xFF253E32),
    tertiary = Color(0xFF486459),
    background = Color(0xFFF7F8F5),
    onBackground = Color(0xFF18231D),
    surface = Color(0xFFF7F8F5),
    onSurface = Color(0xFF18231D),
    surfaceVariant = Color(0xFFE5EDE6),
    onSurfaceVariant = Color(0xFF516057),
    outline = Color(0xFF75867A),
    outlineVariant = Color(0xFFD1DDD3),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F4EE),
    surfaceContainer = Color(0xFFEBF0E9),
    surfaceContainerHigh = Color(0xFFE5EBE3),
    surfaceContainerHighest = Color(0xFFDFE5DE)
)

val ICinemaTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = (-0.25).sp
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 45.sp,
        lineHeight = 52.sp
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 44.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 40.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)

@Composable
fun iCinemaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) LightBlackColorScheme else DayColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Keep the transparent system navigation area visually continuous with
                // the Compose NavigationBar instead of applying the platform scrim.
                window.isNavigationBarContrastEnforced = false
            }

            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ICinemaTypography,
        content = content
    )
}
