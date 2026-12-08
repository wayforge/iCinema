package com.icinema.pages.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home as FilledHome
import androidx.compose.material.icons.filled.VideoLibrary as FilledLibrary
import androidx.compose.material.icons.filled.Search as FilledSearch
import androidx.compose.material.icons.outlined.Home as OutlinedHome
import androidx.compose.material.icons.outlined.VideoLibrary as OutlinedLibrary
import androidx.compose.material.icons.outlined.Search as OutlinedSearch
import androidx.compose.ui.graphics.vector.ImageVector

internal enum class HomeTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    Discover("首页", Icons.Filled.FilledHome, Icons.Outlined.OutlinedHome),
    Search("搜索", Icons.Filled.FilledSearch, Icons.Outlined.OutlinedSearch),
    Mine("片库", Icons.Filled.FilledLibrary, Icons.Outlined.OutlinedLibrary)
}
