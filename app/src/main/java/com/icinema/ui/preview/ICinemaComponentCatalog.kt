package com.icinema.ui.preview

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.icinema.ui.components.ICinemaButtonVariant
import com.icinema.ui.components.ICinemaEmptyState
import com.icinema.ui.components.ICinemaIconAction
import com.icinema.ui.components.ICinemaMediaRow
import com.icinema.ui.components.ICinemaPosterCard
import com.icinema.ui.components.ICinemaPrimaryButton
import com.icinema.ui.components.ICinemaProgress
import com.icinema.ui.components.ICinemaScaffold
import com.icinema.ui.components.ICinemaSectionHeader
import com.icinema.ui.components.ICinemaSelectionChip
import com.icinema.ui.components.ICinemaStatusKind
import com.icinema.ui.components.ICinemaStatusMessage
import com.icinema.ui.components.ICinemaTimeline
import com.icinema.ui.components.ICinemaTopBar
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.iCinemaTheme
import com.icinema.ui.theme.pageGutter

@Preview(name = "Day · 1.0", widthDp = 360, heightDp = 800, fontScale = 1f)
@Preview(name = "Day · 1.3", widthDp = 360, heightDp = 800, fontScale = 1.3f)
@Preview(name = "Day · 2.0", widthDp = 360, heightDp = 800, fontScale = 2f)
@Preview(name = "Night · 1.0", widthDp = 360, heightDp = 800, fontScale = 1f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Night · 1.3", widthDp = 360, heightDp = 800, fontScale = 1.3f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Night · 2.0", widthDp = 360, heightDp = 800, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ICinemaComponentCatalog() {
    iCinemaTheme(darkTheme = isSystemInDarkTheme()) {
        ICinemaScaffold(topBar = {
            ICinemaTopBar("组件样板：每个故事都值得被看见", onBack = {}, actions = {
                ICinemaIconAction("收藏", Icons.Default.Favorite, {}, selected = true)
                ICinemaIconAction("更多", Icons.Default.MoreVert, {})
            })
        }) { padding ->
            BoxWithConstraints(Modifier.padding(padding)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = pageGutter(maxWidth)),
                    verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.md)) {
                    ICinemaSectionHeader("播放与操作", "查看全部", {})
                    ICinemaPrimaryButton(ICinemaPreviewData.longAction, {}, Modifier.fillMaxWidth())
                    ICinemaPrimaryButton("正在加载", {}, loading = true)
                    ICinemaPrimaryButton("暂不可用", {}, enabled = false)
                    ICinemaPrimaryButton("继续播放", {}, supportingLabel = "12:34", variant = ICinemaButtonVariant.Compact)
                    ICinemaPrimaryButton(ICinemaPreviewData.longAction, {}, variant = ICinemaButtonVariant.Compact)
                    Row {
                        ICinemaIconAction("收藏", Icons.Default.Favorite, {}, selected = true)
                        ICinemaIconAction("收藏", Icons.Default.Favorite, {}, selected = false)
                        ICinemaIconAction("更多", Icons.Default.MoreVert, {}, enabled = false)
                    }
                    ICinemaSelectionChip("已选择 · 剧情电影", true, {})
                    ICinemaSelectionChip("未选择 · 这是一段完整的很长的分类标签", false, {})
                    ICinemaSelectionChip("不可选择", false, {}, enabled = false)
                    ICinemaSectionHeader("海报与媒体")
                    ICinemaPosterCard(ICinemaPreviewData.longTitle, null, ICinemaPreviewData.metadata, {}, Modifier.width(160.dp))
                    ICinemaMediaRow(ICinemaPreviewData.longTitle, ICinemaPreviewData.subtitle, null, {}, progress = .35f,
                        trailing = { ICinemaIconAction("更多", Icons.Default.MoreVert, {}) })
                    ICinemaSectionHeader("真实进度与未知进度")
                    ICinemaProgress(.35f, "已播放 35%")
                    ICinemaProgress(null, "暂无播放进度")
                    ICinemaTimeline(.35f, {}, "播放位置")
                    ICinemaSectionHeader("状态与恢复")
                    ICinemaStatusKind.entries.forEach { kind ->
                        ICinemaStatusMessage(kind, when (kind) {
                            ICinemaStatusKind.Info -> "内容已更新"
                            ICinemaStatusKind.Offline -> "当前离线，连接网络后重试"
                            ICinemaStatusKind.Cached -> "正在显示缓存内容"
                            ICinemaStatusKind.Error -> "加载失败，请重试"
                            ICinemaStatusKind.Warning -> "部分内容暂不可用"
                        }, "重试", {})
                    }
                    ICinemaEmptyState(Icons.Outlined.Movie, "还没有内容", "找到喜欢的电影后，它们会出现在这里。",
                        Modifier.height(300.dp), "去发现", {})
                    Text("静态样板 · 无网络请求 · 操作最小 48dp")
                }
            }
        }
    }
}
