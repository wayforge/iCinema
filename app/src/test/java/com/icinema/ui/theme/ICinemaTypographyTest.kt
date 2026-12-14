package com.icinema.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class ICinemaTypographyTest {
    @Test
    fun editorialTitlesAndSupportingTextKeepTheirReadingHierarchy() {
        assertEquals(26.sp, ICinemaTypography.headlineMedium.fontSize)
        assertEquals(34.sp, ICinemaTypography.headlineMedium.lineHeight)
        assertEquals(20.sp, ICinemaTypography.titleLarge.fontSize)
        assertEquals(FontWeight.SemiBold, ICinemaTypography.titleLarge.fontWeight)
        assertEquals(22.sp, ICinemaTypography.bodyMedium.lineHeight)
        assertEquals(18.sp, ICinemaTypography.bodySmall.lineHeight)
    }

    @Test
    fun allRolesUseSystemFallbackWithoutAddedChineseTracking() {
        val styles = ICinemaTypography.run {
            listOf(displayLarge, displayMedium, displaySmall, headlineLarge, headlineMedium,
                headlineSmall, titleLarge, titleMedium, titleSmall, bodyLarge, bodyMedium,
                bodySmall, labelLarge, labelMedium, labelSmall)
        }
        styles.forEach {
            assertEquals(FontFamily.Default, it.fontFamily)
            assertEquals(0.sp, it.letterSpacing)
        }
    }
}
