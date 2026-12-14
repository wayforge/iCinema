package com.icinema.pages.player.adfilter

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.google.gson.Gson
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.ui.theme.iCinemaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HlsAdFilterUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun rejectedSaveKeepsDraftUntilSuccessfulAcknowledgement() {
        var saved: HlsAdFilterContract.UiIntent.SaveRule? = null
        compose.setContent {
            var state by remember { mutableStateOf(HlsAdFilterContract.UiState(rules = listOf(rule))) }
            iCinemaTheme {
                HlsAdFilterPage(state, {}, { intent ->
                    if (intent is HlsAdFilterContract.UiIntent.SaveRule) {
                        saved = intent
                        state = if (intent.playlistUrl == "invalid") state.copy(saveError = "保存失败，请检查地址")
                        else state.copy(saveError = null, savedRevision = state.savedRevision + 1)
                    }
                })
            }
        }
        compose.onNodeWithText("编辑").performScrollTo().performClick()
        compose.onNodeWithText("播放清单 URL").performTextReplacement("invalid")
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("保存失败，请检查地址").assertIsDisplayed()
        compose.onNodeWithText("invalid").assertIsDisplayed()
        compose.onNodeWithText("播放清单 URL").performTextReplacement("https://fixture.invalid/new.m3u8")
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("编辑广告规则").assertDoesNotExist()
        compose.runOnIdle { assertEquals("https://fixture.invalid/new.m3u8", saved?.playlistUrl) }
    }

    @Test fun deletingRuleRequiresObjectConfirmationAndCancelHasNoEffect() {
        val intents = mutableListOf<HlsAdFilterContract.UiIntent>()
        compose.setContent { iCinemaTheme { HlsAdFilterPage(HlsAdFilterContract.UiState(rules = listOf(rule)), {}, intents::add) } }
        compose.onNodeWithText("删除").performScrollTo().performClick()
        compose.onNodeWithText("删除这条广告规则？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(emptyList<HlsAdFilterContract.UiIntent>(), intents) }
        compose.onNodeWithText("删除").performClick()
        compose.onAllNodesWithText("删除").onLast().performClick()
        compose.runOnIdle { assertEquals(listOf(HlsAdFilterContract.UiIntent.DeleteRule("rule-1")), intents) }
    }

    @Test fun largeTextRuleActionsRemainReachable() {
        val intents = mutableListOf<HlsAdFilterContract.UiIntent>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                iCinemaTheme {
                    Box(Modifier.width(360.dp)) { HlsAdFilterPage(HlsAdFilterContract.UiState(rules = listOf(rule)), {}, intents::add) }
                }
            }
        }
        compose.onNodeWithText("播放片段").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(HlsAdFilterContract.UiIntent.PreviewRule("rule-1"), intents.last()) }
        compose.onNodeWithText("校验").performScrollTo().performClick()
        compose.onNodeWithText("开始校验").assertIsDisplayed()
    }

    @Test fun blankAddressesShowFieldErrorsWithoutLosingDraft() {
        val intents = mutableListOf<HlsAdFilterContract.UiIntent>()
        compose.setContent { iCinemaTheme { HlsAdFilterPage(HlsAdFilterContract.UiState(), {}, intents::add) } }
        compose.onNodeWithText("新增").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("请输入播放清单地址").assertIsDisplayed()
        compose.onNodeWithText("请输入广告片段地址").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<HlsAdFilterContract.UiIntent>(), intents) }
    }

    @Test fun rejectedRegexShowsAnErrorAtTheFieldAndCanBeCorrected() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "adfilter-regex-ui-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences(preferenceName, mode)
        }
        try {
            val store = HlsAdRuleStore(context, Gson())
            val saved = store.saveRule(null, rule.playlistUrl, rule.segmentUrl, null).getOrThrow()
            val model = HlsAdFilterViewModel(store)
            model.handleIntent(HlsAdFilterContract.UiIntent.Load)
            compose.setContent {
                val state by model.uiState.collectAsState()
                iCinemaTheme { HlsAdFilterPage(state, {}, model::handleIntent) }
            }
            compose.onNodeWithText("编辑").performScrollTo().performClick()
            compose.onNodeWithText("同类片段正则（可选）").performScrollTo().performTextReplacement("[")
            compose.onNodeWithText("保存").performClick()
            compose.onNodeWithText("正则格式不正确，请检查括号或转义字符。", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            assertEquals(null, store.loadRules().single().urlPattern)
            compose.onNodeWithText("同类片段正则（可选）").performTextReplacement("ad[0-9]")
            compose.onNodeWithText("保存").performClick()
            compose.onNodeWithText("编辑广告规则").assertDoesNotExist()
            val updated = store.loadRules().single()
            assertEquals(saved.id, updated.id)
            assertEquals("ad[0-9]", updated.urlPattern)
        } finally {
            base.deleteSharedPreferences(preferenceName)
        }
    }

    @Test fun emptyRulesExplanationScrollsAtLargeFont() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                iCinemaTheme {
                    Box(Modifier.width(360.dp)) { HlsAdFilterPage(HlsAdFilterContract.UiState(), {}, {}) }
                }
            }
        }
        compose.onNodeWithText("播放时可标记广告，也可在右上角手动新增规则。").performScrollTo().assertIsDisplayed()
    }

    private val rule = HlsAdFilterContract.AdRuleItem(
        id = "rule-1", title = "一条保留真实标识的广告过滤规则", subtitle = "本地规则",
        playlistUrl = "https://fixture.invalid/index.m3u8", segmentUrl = "https://fixture.invalid/ad.ts",
        urlPattern = null, matchText = "https://fixture.invalid/a/very/long/segment-name-that-must-wrap.ts",
        matchType = "URL 精确", createdAtText = "12-11 12:00", hitCount = 0, lastHitAtText = null
    )
}
