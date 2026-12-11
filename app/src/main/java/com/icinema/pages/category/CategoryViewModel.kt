package com.icinema.pages.category

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.data.network.NetworkStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

@HiltViewModel
class CategoryViewModel @Inject constructor(
    private val bizPort: CategoryBizPort,
    private val reducer: CategoryReducer,
    private val selectionStore: CategorySelectionStore,
    private val network: NetworkStatus
) : ViewModel() {

    private val _uiState = MutableStateFlow(CategoryContract.UiState(isOffline = !network.online.value))
    val uiState: StateFlow<CategoryContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<CategoryContract.UiEffect>()
    val uiEffect: Flow<CategoryContract.UiEffect> = _uiEffect.receiveAsFlow()

    init {
        viewModelScope.launch {
            network.online.collect { online ->
                val previous = _uiState.value
                commit(CategoryContract.Mutation.NetworkChanged(!online))
                if (online && previous.isOffline && !previous.hasLoaded) loadCategories()
            }
        }
    }

    fun handleIntent(intent: CategoryContract.UiIntent) {
        when (intent) {
            CategoryContract.UiIntent.Load -> loadCategories()
            is CategoryContract.UiIntent.ToggleCategory -> toggleCategory(intent.categoryId)
            CategoryContract.UiIntent.ToggleSelectAll -> toggleSelectAll()
            CategoryContract.UiIntent.ExitWithoutSave -> exitWithoutSave()
            CategoryContract.UiIntent.SaveAndExit -> saveAndExit()
        }
    }

    private fun loadCategories() {
        if (_uiState.value.isLoading) return
        commit(CategoryContract.Mutation.LoadStarted(true))
        viewModelScope.launch {
            bizPort.loadCategories()
                .onSuccess { categories ->
                    val allIds = categories.map { it.id }.toSet()
                    val persisted = if (selectionStore.hasSavedSelection()) {
                        selectionStore.loadSelectedCategoryIds()
                    } else {
                        allIds
                    }
                    val resolved = selectionStore.resolveVisibleCategoryIds(persisted, allIds)
                    if (persisted != resolved || !selectionStore.hasSavedSelection()) {
                        selectionStore.saveSelectedCategoryIds(resolved)
                    }
                    commit(CategoryContract.Mutation.CategoriesLoaded(categories, resolved))
                }
                .onFailure { error ->
                    val online = network.online.value
                    val message = if (online) error.message ?: "分类加载失败" else "联网后会自动加载分类"
                    commit(CategoryContract.Mutation.LoadFailed(message))
                    if (online) emitEffect(CategoryContract.UiEffect.ShowMessage(message))
                }
        }
    }

    private fun toggleCategory(categoryId: Int) {
        val state = _uiState.value
        if (!state.canEdit || state.categories.none { it.id == categoryId }) return
        val current = state.editingCategoryIds
        val next = if (categoryId in current) current - categoryId else current + categoryId
        commit(CategoryContract.Mutation.CategoryToggled(next))
    }

    private fun toggleSelectAll() {
        val state = _uiState.value
        if (!state.canEdit) return
        val allIds = state.categories.map { it.id }.toSet()
        val current = state.editingCategoryIds
        val next = if (current.size == allIds.size && allIds.isNotEmpty()) {
            emptySet()
        } else {
            allIds
        }
        commit(CategoryContract.Mutation.CategoryToggled(next))
    }

    private fun saveAndExit() {
        val state = _uiState.value
        if (!state.canEdit) return
        val allIds = state.categories.map { it.id }.toSet()
        val previous = selectionStore.loadSelectedCategoryIds()
        val resolved = selectionStore.resolveVisibleCategoryIds(state.editingCategoryIds, allIds)
        selectionStore.saveSelectedCategoryIds(resolved)
        emitEffect(CategoryContract.UiEffect.FinishWithResult(previous != resolved))
    }

    private fun exitWithoutSave() {
        emitEffect(CategoryContract.UiEffect.FinishWithResult(false))
    }

    private fun commit(mutation: CategoryContract.Mutation) {
        _uiState.value = reducer.reduce(_uiState.value, mutation)
    }

    private fun emitEffect(effect: CategoryContract.UiEffect) {
        _uiEffect.trySend(effect)
    }
}
