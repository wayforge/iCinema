package com.icinema.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Android system font with native CJK fallback; no downloaded fonts or tracking.
private fun systemText(size: Int, height: Int, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = 0.sp
)

val ICinemaTypography = Typography(
    displayLarge = systemText(57, 64, FontWeight.Bold),
    displayMedium = systemText(45, 52, FontWeight.Bold),
    displaySmall = systemText(36, 44, FontWeight.Bold),
    headlineLarge = systemText(32, 40, FontWeight.SemiBold),
    headlineMedium = systemText(26, 34, FontWeight.SemiBold),
    headlineSmall = systemText(24, 32, FontWeight.SemiBold),
    titleLarge = systemText(20, 28, FontWeight.SemiBold),
    titleMedium = systemText(16, 24, FontWeight.Medium),
    titleSmall = systemText(14, 20, FontWeight.Medium),
    bodyLarge = systemText(16, 24, FontWeight.Normal),
    bodyMedium = systemText(14, 22, FontWeight.Normal),
    bodySmall = systemText(12, 18, FontWeight.Normal),
    labelLarge = systemText(14, 20, FontWeight.Medium),
    labelMedium = systemText(12, 16, FontWeight.Medium),
    labelSmall = systemText(11, 16, FontWeight.Medium)
)
