package com.icinema.pages.home.mine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.icinema.pages.home.HomeContract
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.HorizontalDivider
import com.icinema.ui.components.ICinemaSectionHeader
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageContentPadding

@Composable
internal fun MinePage(
    state: HomeContract.UiState,
    onOpenHistory: () -> Unit,
    onOpenFavorite: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenCategoryEditor: () -> Unit,
    onOpenAdFilter: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(horizontal = pageContentPadding(maxWidth), vertical = ICinemaDesign.spacing.md)) {
            item {
                Text("你的观影档案", style = MaterialTheme.typography.headlineSmall)
                Text("收藏想看的，找回看过的。", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = ICinemaDesign.spacing.xs, bottom = ICinemaDesign.spacing.lg))
            }
            item {
                LibraryEntry("我的收藏", "留给下一次观看", Icons.Outlined.BookmarkBorder, onOpenFavorite)
            }
            item {
                LibraryEntry("观看历史", "找回影片与进度", Icons.Outlined.History, onOpenHistory)
            }
            item {
                LibraryEntry("离线下载",
                    if (state.downloadActiveCount > 0) "${state.downloadActiveCount} 个任务进行中" else "仅下载你主动选择的影片",
                    Icons.Outlined.Download, onOpenDownloads)
            }
            item { ICinemaSectionHeader("偏好", modifier = Modifier.padding(top = ICinemaDesign.spacing.lg)) }
            item { LibraryEntry("首页分类", "选择常看的内容分类", Icons.Outlined.Tune, onOpenCategoryEditor) }
            item { LibraryEntry("广告过滤规则", "查看已标记规则与最近识别记录", Icons.Outlined.Rule, onOpenAdFilter) }
        }
    }
}

@Composable
private fun LibraryEntry(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = ICinemaDesign.spacing.md), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.md)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(ICinemaDesign.sizes.icon))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xxs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
