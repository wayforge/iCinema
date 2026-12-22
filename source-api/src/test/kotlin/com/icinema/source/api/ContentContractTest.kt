package com.icinema.source.api

import org.junit.Assert.*
import org.junit.Test

class ContentContractTest {
    @Test fun `references retain opaque ids and provider identity`() {
        assertEquals("a/b?c", ContentRef("a", "a/b?c").id)
        assertNotEquals(ContentRef("a", "1"), ContentRef("b", "1"))
    }

    @Test fun `rejects blank references invalid pages and unsupported resources`() {
        assertThrows(IllegalArgumentException::class.java) { ContentRef("", "1") }
        assertThrows(IllegalArgumentException::class.java) { ContentRef("a", " ") }
        assertThrows(IllegalArgumentException::class.java) { PageToken.Number(0) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackResource("javascript:alert(1)") }
        assertThrows(IllegalArgumentException::class.java) { PlaybackResource("https://a.test/play.html") }
        assertEquals("https://a.test/a.m3u8?t=1", PlaybackResource("https://a.test/a.m3u8?t=1").url)
    }
}
