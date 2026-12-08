package com.icinema.pages.player.core

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.icinema.data.network.ResourceUrlResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@UnstableApi
class ResourceDataSpecResolverTest {
    private val resolver = ResourceDataSpecResolver(ResourceUrlResolver())

    @Test
    fun migrationPreservesRangeHeadersMethodBodyAndCacheKey() {
        val body = byteArrayOf(1, 2, 3)
        val customData = Any()
        val original = DataSpec.Builder()
            .setUri("https://vip.dytt-tvs.com/video.mp4?token=a%2Fb")
            .setUriPositionOffset(7)
            .setPosition(100)
            .setLength(200)
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(body)
            .setHttpRequestHeaders(mapOf("Range" to "bytes=100-299"))
            .setKey("original-cache-key")
            .setFlags(DataSpec.FLAG_ALLOW_GZIP)
            .setCustomData(customData)
            .build()

        val resolved = resolver.resolveDataSpec(original)

        assertEquals("https://svip.dyttplay1.com/video.mp4?token=a%2Fb", resolved.uri.toString())
        assertEquals("https://vip.dytt-tvs.com/video.mp4?token=a%2Fb", original.uri.toString())
        assertEquals(7L, resolved.uriPositionOffset)
        assertEquals(100L, resolved.position)
        assertEquals(200L, resolved.length)
        assertEquals(DataSpec.HTTP_METHOD_POST, resolved.httpMethod)
        assertSame(body, resolved.httpBody)
        assertEquals(mapOf("Range" to "bytes=100-299"), resolved.httpRequestHeaders)
        assertEquals("original-cache-key", resolved.key)
        assertEquals(DataSpec.FLAG_ALLOW_GZIP, resolved.flags)
        assertSame(customData, resolved.customData)
    }

    @Test
    fun leavesLocalLoopbackLanAndUnmappedResourcesUnchanged() {
        listOf(
            "file:///storage/video.mp4",
            "content://downloads/42",
            "http://127.0.0.1:1234/hls?u=https%3A%2F%2Fvip.dytt-tvs.com%2Findex.m3u8",
            "http://192.168.1.2:1234/resource",
            "https://cdn.example.com/index.m3u8"
        ).forEach { url ->
            val original = DataSpec(Uri.parse(url))
            assertSame(original, resolver.resolveDataSpec(original))
        }
    }
}
