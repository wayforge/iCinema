package com.icinema.source.runtime

import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.source.api.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in: -Pandroid.testInstrumentationRunnerArguments.liveCms=true; never a CI prerequisite. */
class LiveCmsSmokeTest {
    @Test fun currentCmsThroughBundledJs() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveCms") == "true")
        val gateway = CmsSource.create("legacy-cms", "https://api.dyttcj.com/")
        val categories = gateway.categories().getOrThrow()
        assertTrue(categories.isNotEmpty())
        val page = gateway.browse().getOrThrow()
        assertTrue(page.items.isNotEmpty())
        val card = page.items.first()
        assertTrue(card.title.isNotBlank())
        val detail = gateway.detail(card.ref).getOrThrow()
        assertEquals(card.ref, detail.card.ref)
        val search = gateway.search(card.title).getOrThrow()
        assertTrue(search.items.any { it.ref == card.ref })
        val option = detail.options.firstOrNull { p -> p.episodes.any { it.resource != null } }
        if (option != null) {
            val episode = option.episodes.first { it.resource != null }
            assertEquals(episode.resource, gateway.resolve(PlaybackRequest(card.ref, option.id, episode.id)).getOrThrow())
        }
        println("LIVE_CMS_OK categories=${categories.size} cards=${page.items.size} options=${detail.options.size}")
    }
}
