package com.icinema.pages.player.adfilter

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HlsAdFilterViewModelTest {
    @Test fun failedSaveDoesNotAdvanceRevisionAndLoadPreservesAcknowledgement() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "adfilter-ui-test-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences(preferenceName, mode)
        }
        try {
            val store = HlsAdRuleStore(context, Gson())
            val model = HlsAdFilterViewModel(store)
            model.handleIntent(HlsAdFilterContract.UiIntent.SaveRule(null, "", "https://fixture.invalid/ad.ts", null))
            assertEquals("请输入播放清单地址", model.uiState.value.saveError)
            assertEquals(0, model.uiState.value.savedRevision)
            assertEquals(0, store.loadRules().size)
            model.handleIntent(HlsAdFilterContract.UiIntent.SaveRule(null, "https://fixture.invalid/index.m3u8", "https://fixture.invalid/ad.ts", null))
            assertNull(model.uiState.value.saveError)
            assertEquals(1, model.uiState.value.savedRevision)
            assertEquals(1, model.uiState.value.rules.size)
            model.handleIntent(HlsAdFilterContract.UiIntent.Load)
            assertEquals(1, model.uiState.value.savedRevision)
        } finally {
            base.deleteSharedPreferences(preferenceName)
        }
    }
}
