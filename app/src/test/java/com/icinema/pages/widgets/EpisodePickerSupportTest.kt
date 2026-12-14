package com.icinema.pages.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodePickerSupportTest {

    @Test
    fun oneLongTitleOutsideTheOldSampleRequiresFullTitleLayout() {
        assertFalse(isDenseEpisodeLayout(List(99) { "第${it + 1}集" } + "特别篇：完整标题不能被数字代替"))
    }

    @Test
    fun numberedPeriodTitlesKeepTheirFullInformation() {
        assertFalse(isShortEpisodeTitle("第12期"))
        assertEquals(1, episodeColumnCount(360f, 1f, listOf("第12期", "第13期")))
        assertFalse(isShortEpisodeTitle("2026年12月11日"))
        assertTrue(isShortEpisodeTitle("第12集"))
    }

    @Test
    fun columnsReduceForLargeFontAndAlwaysRespectLongTitles() {
        val titles = List(6) { "第${it + 1}集" }
        assertEquals(3, episodeColumnCount(360f, 1f, titles))
        assertEquals(2, episodeColumnCount(360f, 2f, titles))
        assertEquals(1, episodeColumnCount(768f, 1f, titles + "特别篇完整长名"))
        assertEquals(1, episodeColumnCount(360f, 1f, listOf("第1集")))
    }

    @Test
    fun previewCentersOnListPositionNotSparseIdentity() {
        assertEquals(46..54, episodePreviewBounds(49, 100, 3))
        assertEquals(0..2, episodePreviewBounds(2, 3, 3))
        assertEquals(91..99, episodePreviewBounds(99, 100, 3))
        assertTrue(episodePreviewBounds(0, 0, 3).isEmpty())
        assertEquals(0..5, episodePreviewBounds(0, 6, 3))
    }

    @Test
    fun browseRetainsAnchorUntilContextTargetOrDataChanges() {
        val ids = listOf("42/a/0", "42/a/3", "42/a/8")
        val browsing = EpisodeBrowseState("42/a", "42/a/0", 0, "42/a/8", 17, true)
        assertEquals(browsing, reconcileEpisodeBrowse(browsing, "42/a", ids, ids[0]))
        assertEquals(ids[1], reconcileEpisodeBrowse(browsing, "42/a", ids, ids[1]).firstVisibleItemId)
        assertEquals(ids[0], reconcileEpisodeBrowse(browsing, "42/a", ids.take(2), ids[0]).firstVisibleItemId)
        assertEquals("other/0", reconcileEpisodeBrowse(browsing, "other", listOf("other/0"), "other/0").firstVisibleItemId)
    }

    @Test
    fun browseRetainsOffsetWhenNavigationIsTheFirstVisibleItem() {
        val ids = List(100) { "42/a/$it" }
        val navigation = EpisodeBrowseState("42/a", ids[49], 2, offset = 24,
            activelyBrowsing = true, firstVisibleNavigation = true)
        assertEquals(navigation, reconcileEpisodeBrowse(navigation, "42/a", ids, ids[49]))
        assertEquals(EpisodeBrowseState("42/a", ids[0], firstVisibleItemId = ids[0]),
            reconcileEpisodeBrowse(navigation, "42/a", ids, ids[0]))
    }

    @Test
    fun rangeSize_scalesWithTotal() {
        assertEquals(1, episodeRangeSize(0))
        assertEquals(12, episodeRangeSize(12))
        assertEquals(24, episodeRangeSize(24))
        assertEquals(20, episodeRangeSize(25))
        assertEquals(20, episodeRangeSize(100))
        assertEquals(50, episodeRangeSize(101))
        assertEquals(50, episodeRangeSize(500))
        assertEquals(100, episodeRangeSize(501))
        assertEquals(100, episodeRangeSize(1000))
    }

    @Test
    fun rangeCount_forThousandEpisodes() {
        assertEquals(10, episodeRangeCount(1000))
        assertEquals(1, episodeRangeCount(18))
        assertEquals(2, episodeRangeCount(30))
    }

    @Test
    fun rangeIndex_locatesCurrentEpisode() {
        assertEquals(0, episodeRangeIndex(0, 1000))
        assertEquals(8, episodeRangeIndex(836, 1000)) // 801-900
        assertEquals(9, episodeRangeIndex(999, 1000))
        assertEquals(1, episodeRangeIndex(20, 30)) // size 20 → 21-30
    }

    @Test
    fun rangeBounds_areHalfOpenByIndex() {
        val bounds = episodeRangeBounds(8, 1000)
        assertEquals(800, bounds.first)
        assertEquals(899, bounds.last)
    }

    @Test
    fun denseLayout_whenMostTitlesAreNumeric() {
        val titles = List(30) { "第${it + 1}集" }
        assertTrue(isDenseEpisodeLayout(titles))
        assertTrue(isShortEpisodeTitle("12"))
        assertTrue(isShortEpisodeTitle("EP12"))
        assertTrue(isShortEpisodeTitle("E-3"))
        assertFalse(isShortEpisodeTitle("HD中字完整版"))
        assertEquals("12", denseEpisodeLabel("第12集", 11))
    }

    @Test
    fun infoLayout_whenTitlesAreNames() {
        val titles = listOf("枪版", "HD中字", "导演剪辑版", "预告片")
        assertFalse(isDenseEpisodeLayout(titles))
    }
}
