package com.icinema.pages.home.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.Category
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageGutter

@Composable
internal fun CategoryBar(
    categories: List<Category>,
    selectedCategoryId: Int?,
    onCategorySelected: (Int?) -> Unit
) {
    if (categories.isEmpty()) return
    val listState = rememberLazyListState()
    val selectedIndex = if (selectedCategoryId == null) 0 else
        (categories.indexOfFirst { it.id == selectedCategoryId } + 1).coerceAtLeast(0)
    LaunchedEffect(selectedIndex, categories.size) { listState.animateScrollToItem(selectedIndex) }

    BoxWithConstraints {
        val gutter = pageGutter(maxWidth)
        Column {
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                contentPadding = PaddingValues(horizontal = gutter),
                horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.lg)
            ) {
                item(key = "all") { CategoryTab("全部", selectedCategoryId == null) { onCategorySelected(null) } }
                items(categories, key = { it.id }) { category ->
                    CategoryTab(category.name, selectedCategoryId == category.id) { onCategorySelected(category.id) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun CategoryTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.heightIn(min = ICinemaDesign.sizes.touchMin).widthIn(min = ICinemaDesign.sizes.touchMin)
            .selectable(selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, Modifier.padding(vertical = ICinemaDesign.spacing.sm),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.width(20.dp).height(3.dp).background(
            if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
            MaterialTheme.shapes.extraSmall))
    }
}
