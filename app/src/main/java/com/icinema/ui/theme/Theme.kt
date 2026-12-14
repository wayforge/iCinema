package com.icinema.ui.theme

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.icinema.ui.brand.areSystemAnimationsEnabled

/** Apply the app-wide edge-to-edge policy before the first Compose frame. */
fun ComponentActivity.enableICinemaEdgeToEdge() {
    enableEdgeToEdge(
        navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        window.isNavigationBarContrastEnforced = false
    }
}

@Composable
fun iCinemaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) ICinemaDarkColorScheme else ICinemaLightColorScheme
    val statusColors = if (darkTheme) ICinemaDarkStatusColors else ICinemaLightStatusColors
    val motion = DefaultICinemaMotion.withReducedMotion(!rememberSystemMotionEnabled())

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalICinemaSpacing provides DefaultICinemaSpacing,
        LocalICinemaSizes provides DefaultICinemaSizes,
        LocalICinemaMotion provides motion,
        LocalICinemaStatusColors provides statusColors,
        LocalPlayerOverlay provides ICinemaPlayerOverlayTokens
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ICinemaTypography,
            shapes = ICinemaShapes,
            content = content
        )
    }
}

/** Reuse brand policy, and refresh after returning from system accessibility settings. */
@Composable
private fun rememberSystemMotionEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalView.current.isInEditMode
    var enabled by remember(context, isPreview) {
        mutableStateOf(isPreview || areSystemAnimationsEnabled(context))
    }
    DisposableEffect(context, lifecycleOwner, isPreview) {
        val observer = LifecycleEventObserver { _, event ->
            if (!isPreview && event == Lifecycle.Event.ON_RESUME) {
                enabled = areSystemAnimationsEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return enabled
}
