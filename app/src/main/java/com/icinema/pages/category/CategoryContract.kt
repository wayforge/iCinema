package com.icinema.pages.category

import com.icinema.domain.model.Category

object CategoryContract {
    data class UiState(
        val categories: List<Category> = emptyList(),
        val editingCategoryIds: Set<Int> = emptySet(),
        val isLoading: Boolean = false,
        val error: String? = null,
        val hasLoaded: Boolean = false,
        val savedCategoryIds: Set<Int> = emptySet(),
        val isOffline: Boolean = false
    ) {
        val canEdit: Boolean get() = hasLoaded && !isLoading && error == null
        val isDirty: Boolean get() = editingCategoryIds != savedCategoryIds
    }

    sealed interface UiIntent {
        data object Load : UiIntent
        data class ToggleCategory(val categoryId: Int) : UiIntent
        data object ToggleSelectAll : UiIntent
        data object ExitWithoutSave : UiIntent
        data object SaveAndExit : UiIntent
    }

    sealed interface UiEffect {
        data class FinishWithResult(val changed: Boolean) : UiEffect
        data class ShowMessage(val message: String) : UiEffect
    }

    sealed interface Mutation {
        data class LoadStarted(val loading: Boolean) : Mutation
        data class CategoriesLoaded(
            val categories: List<Category>,
            val editingCategoryIds: Set<Int>
        ) : Mutation
        data class CategoryToggled(val categoryIds: Set<Int>) : Mutation
        data class LoadFailed(val message: String) : Mutation
        data class NetworkChanged(val isOffline: Boolean) : Mutation
    }
}
