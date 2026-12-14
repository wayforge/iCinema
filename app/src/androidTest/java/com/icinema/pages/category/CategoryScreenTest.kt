package com.icinema.pages.category

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.domain.model.Category
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CategoryScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun failedLoadDisablesSavingAndSelectingAndAllowsRetry() {
        val intents = mutableListOf<CategoryContract.UiIntent>()
        compose.setContent {
            iCinemaTheme { CategoryContent(CategoryContract.UiState(error = "连接失败"), intents::add) }
        }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("全选").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle { assertEquals(listOf(CategoryContract.UiIntent.Load), intents) }
    }

    @Test
    fun loadingExistingCategoriesDisablesSavingAndSelecting() {
        compose.setContent {
            iCinemaTheme { CategoryContent(loaded.copy(isLoading = true), {}) }
        }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("全不选").assertIsNotEnabled()
        compose.onNodeWithText("电影").assertIsNotEnabled()
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun toolbarAndSystemBackShareDiscardConfirmation() {
        val intents = mutableListOf<CategoryContract.UiIntent>()
        compose.setContent {
            iCinemaTheme { CategoryContent(loaded.copy(editingCategoryIds = emptySet()), intents::add) }
        }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("放弃未保存的修改？").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<CategoryContract.UiIntent>(), intents) }
        compose.onNodeWithText("继续编辑").performClick()
        compose.waitUntilDoesNotExist(hasText("放弃未保存的修改？"), timeoutMillis = 5_000)
        Espresso.pressBack()
        compose.waitUntilExactlyOneExists(hasText("放弃未保存的修改？"), timeoutMillis = 5_000)
        compose.onNodeWithText("放弃未保存的修改？").assertIsDisplayed()
        compose.onNodeWithText("放弃修改").performClick()
        compose.runOnIdle { assertEquals(listOf(CategoryContract.UiIntent.ExitWithoutSave), intents) }
    }

    private val loaded = CategoryContract.UiState(
        categories = listOf(Category(1, "电影", null)), editingCategoryIds = setOf(1),
        savedCategoryIds = setOf(1), hasLoaded = true
    )
}
