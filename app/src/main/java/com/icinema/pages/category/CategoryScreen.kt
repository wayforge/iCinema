package com.icinema.pages.category

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LibraryTopBar

@Composable
fun CategoryScreen(viewModel: CategoryViewModel, onSaved: (Boolean) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) { viewModel.handleIntent(CategoryContract.UiIntent.Load) }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is CategoryContract.UiEffect.FinishWithResult -> onSaved(effect.changed)
                is CategoryContract.UiEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }
    CategoryContent(state, viewModel::handleIntent, snackbarHostState)
}

@Composable
internal fun CategoryContent(
    state: CategoryContract.UiState,
    onIntent: (CategoryContract.UiIntent) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val requestExit: () -> Unit = {
        if (state.isDirty) confirmDiscard = true else onIntent(CategoryContract.UiIntent.ExitWithoutSave)
    }
    BackHandler(onBack = requestExit)
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("放弃未保存的修改？") },
            text = { Text("分类显示设置尚未保存，返回后会保留原来的选择。") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onIntent(CategoryContract.UiIntent.ExitWithoutSave) }) { Text("放弃修改") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } }
        )
    }
    Scaffold(
        topBar = {
            LibraryTopBar("首页分类", requestExit) {
                val allSelected = state.categories.isNotEmpty() && state.editingCategoryIds.size == state.categories.size
                TextButton(onClick = { onIntent(CategoryContract.UiIntent.ToggleSelectAll) }, enabled = state.canEdit) {
                    Text(if (allSelected) "全不选" else "全选")
                }
                TextButton(onClick = { onIntent(CategoryContract.UiIntent.SaveAndExit) }, enabled = state.canEdit) { Text("保存") }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        when {
            state.isLoading && state.categories.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.categories.isEmpty() -> LibraryEmptyState(
                icon = Icons.Outlined.Category,
                title = if (state.isOffline) "还没有本地分类" else "暂无可用分类",
                subtitle = if (state.isOffline) "联网后会自动加载分类" else state.error ?: "当前片源暂未提供分类。",
                onRetry = if (!state.isOffline && state.error != null) ({ onIntent(CategoryContract.UiIntent.Load) }) else null,
                modifier = Modifier.padding(padding)
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("已显示 ${state.editingCategoryIds.size} / ${state.categories.size} 个分类", style = MaterialTheme.typography.titleSmall)
                        Text("选择首页中显示的分类，关闭全部分类后仍可搜索影片。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (state.isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (!state.isOffline && state.error != null) item {
                    Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onIntent(CategoryContract.UiIntent.Load) }) { Text("重试") }
                }
                items(state.categories, key = { it.id }) { category ->
                    val selected = category.id in state.editingCategoryIds
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .toggleable(
                                    value = selected,
                                    enabled = state.canEdit,
                                    role = Role.Switch,
                                    onValueChange = { onIntent(CategoryContract.UiIntent.ToggleCategory(category.id)) }
                                )
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(category.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(checked = selected, onCheckedChange = null, enabled = state.canEdit)
                        }
                    }
                }
            }
        }
    }
}
