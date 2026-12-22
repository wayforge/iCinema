package com.icinema.source.runtime

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Explicit live publication test. No GitHub authentication or test trust override. */
class LivePluginUpdateTest {
    @Test fun anonymousPublishedPluginsDownloadExecuteAndReopen() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlugins") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File.createTempFile("live-plugins", "test", context.cacheDir).apply { delete(); mkdirs() }
        val probe = """var plugin={key:'update-probe',apiVersion:1,version:'1.0.0',
            request:function(){return {value:[{id:'probe',name:'bundled-v1',parentId:null}]};},parse:function(){}};"""
        fun sdk() = PluginManager(directory,
            "https://raw.githubusercontent.com/wayforge/icinema-plugins/main/manifest.json",
            listOf(PluginDefinition("cms", CmsSource.bundledScript()), PluginDefinition("update-probe", probe)))
        try {
            val first = sdk()
            val gateway = first.gateway("probe", "update-probe", "https://api.example.test/")
            assertEquals("bundled-v1", gateway.categories().getOrThrow().single().name)
            val result = first.refreshPlugins()
            assertFalse(result.manifestFailed)
            assertEquals(listOf(PluginUpdateStatus.UPDATED, PluginUpdateStatus.UPDATED), result.plugins.map { it.status })
            val versions = first.installedVersions()
            assertEquals("remote-update-${versions["update-probe"]}", gateway.categories().getOrThrow().single().name)
            val reopened = sdk()
            assertEquals(versions, reopened.installedVersions())
            assertEquals(gateway.categories(), reopened.gateway("probe", "update-probe", "https://api.example.test/").categories())
            assertTrue(reopened.gateway("legacy-cms", "cms", "https://api.dyttcj.com/")
                .categories().getOrThrow().isNotEmpty())
            assertTrue(reopened.refreshPlugins().plugins.all { it.status == PluginUpdateStatus.CURRENT })
            println("LIVE_PLUGIN_UPDATE_OK versions=$versions remoteRule=executed reopen=verified")
        } finally { directory.deleteRecursively() }
    }
}
