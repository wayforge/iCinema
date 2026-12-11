package com.icinema.pages.category

import com.icinema.testNetworkStatus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.domain.model.Category
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CategoryViewModelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val viewModelStore = ViewModelStore()
    private lateinit var preferenceName: String
    private lateinit var preferences: SharedPreferences
    private lateinit var store: CategorySelectionStore

    // A real preference store in an isolated namespace; production selections are never touched.
    @Before
    fun setUp() {
        preferenceName = "category_test_${System.nanoTime()}"
        preferences = instrumentation.targetContext.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(preferenceName, mode)
        }
        store = CategorySelectionStore(context)
    }

    @After
    fun tearDown() {
        try {
            instrumentation.runOnMainSync { viewModelStore.clear() }
        } finally {
            if (::preferenceName.isInitialized) {
                try {
                    // Wait for this fixture's pending apply writes before deleting its preference file.
                    if (::preferences.isInitialized) preferences.edit().clear().commit()
                } finally {
                    instrumentation.targetContext.deleteSharedPreferences(preferenceName)
                }
            }
        }
    }

    private fun createModel(bizPort: CategoryBizPort): CategoryViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CategoryViewModel(bizPort, CategoryReducer(), store, testNetworkStatus()) as T
        }
        return ViewModelProvider(viewModelStore, factory)[CategoryViewModel::class.java]
    }

    @Test
    fun savingBeforeLoadPreservesPersistedSelection() {
        store.saveSelectedCategoryIds(setOf(9))
        instrumentation.runOnMainSync {
            val model = createModel(object : CategoryBizPort {
                override suspend fun loadCategories() = Result.success(emptyList<Category>())
            })
            model.handleIntent(CategoryContract.UiIntent.SaveAndExit)
            assertEquals(setOf(9), store.loadSelectedCategoryIds())
        }
    }

    @Test
    fun loadingAndFailureCannotSaveOrSelectAll() {
        store.saveSelectedCategoryIds(setOf(9))
        val response = CompletableDeferred<Result<List<Category>>>()
        lateinit var model: CategoryViewModel
        instrumentation.runOnMainSync {
            model = createModel(object : CategoryBizPort {
                override suspend fun loadCategories() = response.await()
            })
            model.handleIntent(CategoryContract.UiIntent.Load)
            model.handleIntent(CategoryContract.UiIntent.ToggleSelectAll)
            model.handleIntent(CategoryContract.UiIntent.SaveAndExit)
            assertTrue(model.uiState.value.isLoading)
            assertEquals(setOf(9), store.loadSelectedCategoryIds())
            response.complete(Result.failure(IllegalStateException("连接失败")))
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertEquals("连接失败", model.uiState.value.error)
            model.handleIntent(CategoryContract.UiIntent.ToggleCategory(9))
            model.handleIntent(CategoryContract.UiIntent.ToggleSelectAll)
            model.handleIntent(CategoryContract.UiIntent.SaveAndExit)
            assertTrue(model.uiState.value.editingCategoryIds.isEmpty())
            assertEquals(setOf(9), store.loadSelectedCategoryIds())
        }
    }

    @Test
    fun successfulLoadCanSaveEmptySelection() {
        store.saveSelectedCategoryIds(setOf(1, 2))
        lateinit var model: CategoryViewModel
        instrumentation.runOnMainSync {
            model = createModel(object : CategoryBizPort {
                override suspend fun loadCategories() = Result.success(
                    listOf(Category(1, "电影", null), Category(2, "剧集", null))
                )
            })
            model.handleIntent(CategoryContract.UiIntent.Load)
            model.handleIntent(CategoryContract.UiIntent.ToggleSelectAll)
        }
        runBlocking {
            val effect = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(1_000) { model.uiEffect.first() }
            }
            instrumentation.runOnMainSync { model.handleIntent(CategoryContract.UiIntent.SaveAndExit) }
            assertEquals(CategoryContract.UiEffect.FinishWithResult(true), effect.await())
        }
        assertTrue(store.hasSavedSelection())
        assertTrue(store.loadSelectedCategoryIds().isEmpty())
    }

    @Test
    fun unknownCategoryIdCannotChangeSelection() {
        store.saveSelectedCategoryIds(setOf(1))
        instrumentation.runOnMainSync {
            val model = createModel(object : CategoryBizPort {
                override suspend fun loadCategories() = Result.success(listOf(Category(1, "电影", null)))
            })
            model.handleIntent(CategoryContract.UiIntent.Load)
            model.handleIntent(CategoryContract.UiIntent.ToggleCategory(999))
            assertEquals(setOf(1), model.uiState.value.editingCategoryIds)
            assertTrue(!model.uiState.value.isDirty)
        }
    }

    @Test
    fun refreshAndFailurePreserveLastSuccessfulSelection() {
        store.saveSelectedCategoryIds(setOf(1, 2))
        val response = CompletableDeferred<Result<List<Category>>>()
        lateinit var model: CategoryViewModel
        instrumentation.runOnMainSync {
            model = createModel(object : CategoryBizPort {
                private var requests = 0
                override suspend fun loadCategories(): Result<List<Category>> = if (requests++ == 0) {
                    Result.success(listOf(Category(1, "电影", null), Category(2, "剧集", null)))
                } else {
                    response.await()
                }
            })
            model.handleIntent(CategoryContract.UiIntent.Load)
            model.handleIntent(CategoryContract.UiIntent.ToggleCategory(2))
            model.handleIntent(CategoryContract.UiIntent.Load)
            model.handleIntent(CategoryContract.UiIntent.ToggleCategory(1))
            model.handleIntent(CategoryContract.UiIntent.ToggleSelectAll)
            model.handleIntent(CategoryContract.UiIntent.SaveAndExit)
            assertTrue(model.uiState.value.isLoading)
            assertEquals(setOf(1), model.uiState.value.editingCategoryIds)
            assertEquals(setOf(1, 2), store.loadSelectedCategoryIds())
            response.complete(Result.failure(IllegalStateException("刷新失败")))
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertEquals("刷新失败", model.uiState.value.error)
            model.handleIntent(CategoryContract.UiIntent.ToggleCategory(1))
            model.handleIntent(CategoryContract.UiIntent.ToggleSelectAll)
            model.handleIntent(CategoryContract.UiIntent.SaveAndExit)
            assertEquals(setOf(1), model.uiState.value.editingCategoryIds)
            assertEquals(setOf(1, 2), store.loadSelectedCategoryIds())
        }
    }
}
