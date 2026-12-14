package com.icinema.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.icinema.pages.widgets.episodeSelectionColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ICinemaColorContrastTest {
    @Test
    fun selectedEpisodeTextIsReadableOnTheActualDetailSurface() {
        listOf(ICinemaLightColorScheme, ICinemaDarkColorScheme).forEach { scheme ->
            val selection = episodeSelectionColors(scheme)
            val renderedContainer = selection.container.compositeOver(scheme.surfaceContainerLow)
            assertContrast("selected episode text", selection.content, renderedContainer, 4.5)
            assertEquals(1f, selection.container.alpha, 0f)
            assertEquals(scheme.primaryContainer, selection.container)
            assertEquals(scheme.onPrimaryContainer, selection.content)
        }
    }

    @Test
    fun bothPalettesKeepTextReadableOnTheirActualSurfaces() {
        listOf(ICinemaLightColorScheme, ICinemaDarkColorScheme).forEach { scheme ->
            val surfaces = scheme.run {
                listOf(background, surface, surfaceVariant, surfaceDim, surfaceBright,
                    surfaceContainerLowest, surfaceContainerLow, surfaceContainer,
                    surfaceContainerHigh, surfaceContainerHighest)
            }
            surfaces.forEach { background ->
                assertContrast("primary text", scheme.onSurface, background, 4.5)
                assertContrast("secondary text", scheme.onSurfaceVariant, background, 4.5)
                assertContrast("essential boundary", scheme.outline, background, 3.0)
            }
            // Primary text is used on page / input / menu surfaces, not the highest container.
            listOf(scheme.background, scheme.surfaceContainer, scheme.surfaceContainerHigh).forEach {
                assertContrast("action text", scheme.primary, it, 4.5)
            }
            textPairs(scheme).forEach { (foreground, background) ->
                assertContrast("paired role", foreground, background, 4.5)
            }
        }
    }

    @Test
    fun brandColorsUseTheApprovedDayAndNightPalettes() {
        assertEquals(Color(0xFFA84218), ICinemaLightColorScheme.primary)
        assertEquals(Color(0xFFF7F5F0), ICinemaLightColorScheme.background)
        assertEquals(Color(0xFFFFB38A), ICinemaDarkColorScheme.primary)
        assertEquals(Color(0xFF111214), ICinemaDarkColorScheme.background)
    }

    @Test
    fun auxiliaryAccentsStayNeutralInsteadOfFallingBackToMaterialPurple() {
        listOf(ICinemaLightColorScheme, ICinemaDarkColorScheme).forEach {
            assertEquals(it.secondary, it.tertiary)
            assertEquals(it.onSecondary, it.onTertiary)
            assertEquals(it.secondaryContainer, it.tertiaryContainer)
            assertEquals(it.onSecondaryContainer, it.onTertiaryContainer)
            assertEquals(it.primary, it.surfaceTint)
        }
        assertEquals(ICinemaDarkColorScheme.primary, ICinemaLightColorScheme.inversePrimary)
        assertEquals(ICinemaLightColorScheme.primary, ICinemaDarkColorScheme.inversePrimary)
    }

    @Test
    fun warningsRemainReadableWithoutBecomingErrorColors() {
        listOf(ICinemaLightStatusColors, ICinemaDarkStatusColors).forEach {
            assertContrast("warning", it.onWarningContainer, it.warningContainer, 4.5)
        }
    }

    @Test
    fun playerControlsRemainReadableOverTheBrightestVideo() {
        val overlay = ICinemaPlayerOverlayTokens
        val scrimOverWhite = Color(
            red = 1f - overlay.controlScrim.alpha,
            green = 1f - overlay.controlScrim.alpha,
            blue = 1f - overlay.controlScrim.alpha
        )
        assertTrue(overlay.controlScrim.alpha >= 0.64f)
        assertContrast("video text", overlay.content, scrimOverWhite, 4.5)
        assertContrast("secondary video text", overlay.secondaryContent, scrimOverWhite, 4.5)
        assertContrast("video boundary", overlay.track, scrimOverWhite, 3.0)
        assertContrast("player action", overlay.onAction, overlay.action, 4.5)
        assertContrast("player panel", overlay.panelContent, overlay.panel, 4.5)
    }

    private fun textPairs(scheme: ColorScheme) = scheme.run {
        listOf(onBackground to background, onPrimary to primary,
            onPrimaryContainer to primaryContainer, onSecondary to secondary,
            onSecondaryContainer to secondaryContainer, onTertiary to tertiary,
            onTertiaryContainer to tertiaryContainer, onError to error,
            onErrorContainer to errorContainer, inverseOnSurface to inverseSurface,
            inversePrimary to inverseSurface)
    }

    private fun assertContrast(label: String, foreground: Color, background: Color, minimum: Double) {
        val a = luminance(foreground)
        val b = luminance(background)
        val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
        assertTrue("$label: $foreground on $background has contrast $ratio < $minimum", ratio >= minimum)
    }

    private fun luminance(color: Color): Double {
        fun linear(value: Float): Double = if (value <= 0.04045f) value / 12.92
            else ((value + 0.055) / 1.055).pow(2.4)
        return linear(color.red) * 0.2126 + linear(color.green) * 0.7152 + linear(color.blue) * 0.0722
    }
}
