package com.icinema.pages.category

import com.icinema.domain.model.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryReducerTest {
    private val reducer = CategoryReducer()
    private val categories = listOf(Category(1, "电影", null), Category(2, "剧集", null))

    @Test
    fun selectionCannotChangeBeforeLoadSucceeds() {
        val state = CategoryContract.UiState()
        assertEquals(state, reducer.reduce(state, CategoryContract.Mutation.CategoryToggled(setOf(1))))
    }

    @Test
    fun selectionCannotChangeDuringRefresh() {
        val loaded = reducer.reduce(
            CategoryContract.UiState(),
            CategoryContract.Mutation.CategoriesLoaded(categories, setOf(1))
        )
        val loading = reducer.reduce(loaded, CategoryContract.Mutation.LoadStarted(true))
        assertEquals(loading, reducer.reduce(loading, CategoryContract.Mutation.CategoryToggled(emptySet())))
    }

    @Test
    fun selectionCannotChangeAfterLoadFails() {
        val failed = reducer.reduce(CategoryContract.UiState(), CategoryContract.Mutation.LoadFailed("连接失败"))
        assertEquals(failed, reducer.reduce(failed, CategoryContract.Mutation.CategoryToggled(setOf(1))))
    }

    @Test
    fun successfulLoadAllowsSelectingNone() {
        val loaded = reducer.reduce(
            CategoryContract.UiState(),
            CategoryContract.Mutation.CategoriesLoaded(categories, setOf(1, 2))
        )
        assertEquals(emptySet<Int>(), reducer.reduce(loaded, CategoryContract.Mutation.CategoryToggled(emptySet())).editingCategoryIds)
    }

    @Test
    fun dirtyStateTracksChangesAgainstTheLoadedSelection() {
        val loaded = reducer.reduce(
            CategoryContract.UiState(),
            CategoryContract.Mutation.CategoriesLoaded(categories, setOf(1))
        )
        assertFalse(loaded.isDirty)
        val edited = reducer.reduce(loaded, CategoryContract.Mutation.CategoryToggled(emptySet()))
        assertTrue(edited.isDirty)
        assertEquals(setOf(1), edited.savedCategoryIds)
        assertFalse(reducer.reduce(edited, CategoryContract.Mutation.CategoryToggled(setOf(1))).isDirty)
    }

    @Test
    fun unknownCategoryIdsCannotEnterTheSelection() {
        val loaded = reducer.reduce(
            CategoryContract.UiState(),
            CategoryContract.Mutation.CategoriesLoaded(categories, setOf(1))
        )
        assertEquals(loaded, reducer.reduce(loaded, CategoryContract.Mutation.CategoryToggled(setOf(1, 999))))
    }

    @Test
    fun selectionCannotChangeAfterRefreshFails() {
        val loaded = reducer.reduce(
            CategoryContract.UiState(),
            CategoryContract.Mutation.CategoriesLoaded(categories, setOf(1))
        )
        val failed = reducer.reduce(loaded, CategoryContract.Mutation.LoadFailed("刷新失败"))
        assertEquals(failed, reducer.reduce(failed, CategoryContract.Mutation.CategoryToggled(emptySet())))
    }
}
