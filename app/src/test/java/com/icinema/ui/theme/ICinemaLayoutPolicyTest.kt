package com.icinema.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ICinemaLayoutPolicyTest {
    @Test
    fun phoneColumnsRespectGuttersAndFontScale() {
        assertEquals(2, posterColumnCount(360.dp, 20.dp, 1f))
        assertEquals(3, posterColumnCount(412.dp, 20.dp, 1f))
        assertEquals(1, posterColumnCount(360.dp, 20.dp, 2f))
    }

    @Test
    fun fontThresholdsReduceColumnsWithoutShrinkingText() {
        assertEquals(3, posterColumnCount(412.dp, 20.dp, 1.299f))
        assertEquals(2, posterColumnCount(412.dp, 20.dp, 1.3f))
        assertEquals(2, posterColumnCount(360.dp, 20.dp, 1.799f))
        assertEquals(1, posterColumnCount(360.dp, 20.dp, 1.8f))
    }

    @Test
    fun fractionalWidthsAreNotRoundedUpToAnExtraColumn() {
        assertEquals(2, posterColumnCount(375.99.dp, 20.dp, 1f))
        assertEquals(3, posterColumnCount(376.dp, 20.dp, 1f))
    }

    @Test
    fun widthAlreadyExcludesSystemInsetsButStillIncludesPageGutters() {
        val window = 400.dp
        val horizontalInsets = 40.dp
        assertEquals(2, posterColumnCount(window - horizontalInsets, 20.dp, 1f))
    }

    @Test
    fun narrowAndLargeWindowsStayBounded() {
        assertEquals(1, posterColumnCount(0.dp, 20.dp, 1f))
        assertEquals(1, posterColumnCount(32.dp, 20.dp, 1f))
        assertEquals(10, posterColumnCount(2000.dp, 32.dp, 1f))
        assertEquals(6, posterColumnCount(2000.dp, 32.dp, 2f))
    }

    @Test
    fun guttersUseAvailableWindowWidth() {
        assertEquals(16.dp, pageGutter(359.9.dp))
        assertEquals(20.dp, pageGutter(360.dp))
        assertEquals(24.dp, pageGutter(600.dp))
        assertEquals(32.dp, pageGutter(840.dp))
    }

    @Test
    fun expandedPagesCenterCappedContentAndKeepStandardGutterAtSmallerWidths() {
        assertEquals(200.dp, pageContentPadding(1600.dp))
        assertEquals(32.dp, pageContentPadding(1240.dp))
        assertEquals(20.dp, pageContentPadding(412.dp))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unspecifiedWidthIsRejected() {
        posterColumnCount(androidx.compose.ui.unit.Dp.Unspecified)
    }

    @Test(expected = IllegalArgumentException::class)
    fun infiniteWidthIsRejected() {
        posterColumnCount(androidx.compose.ui.unit.Dp.Infinity)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeGutterIsRejected() {
        posterColumnCount(360.dp, (-1).dp)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroFontScaleIsRejected() {
        posterColumnCount(360.dp, 20.dp, 0f)
    }
}
