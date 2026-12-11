package com.icinema.pages.category

import javax.inject.Inject

class CategoryReducer @Inject constructor() {
    fun reduce(
        current: CategoryContract.UiState,
        mutation: CategoryContract.Mutation
    ): CategoryContract.UiState {
        return when (mutation) {
            is CategoryContract.Mutation.LoadStarted -> {
                current.copy(isLoading = mutation.loading, error = null)
            }

            is CategoryContract.Mutation.CategoriesLoaded -> {
                current.copy(
                    categories = mutation.categories,
                    editingCategoryIds = mutation.editingCategoryIds,
                    isLoading = false,
                    error = null,
                    hasLoaded = true,
                    savedCategoryIds = mutation.editingCategoryIds
                )
            }

            is CategoryContract.Mutation.CategoryToggled -> {
                if (!current.canEdit) {
                    current
                } else {
                    val validIds = current.categories.map { it.id }.toSet()
                    if (validIds.containsAll(mutation.categoryIds)) {
                        current.copy(editingCategoryIds = mutation.categoryIds)
                    } else {
                        current
                    }
                }
            }

            is CategoryContract.Mutation.LoadFailed -> {
                current.copy(isLoading = false, error = mutation.message)
            }

            is CategoryContract.Mutation.NetworkChanged -> current.copy(isOffline = mutation.isOffline)
        }
    }
}
