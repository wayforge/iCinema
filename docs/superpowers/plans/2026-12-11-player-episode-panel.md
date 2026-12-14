# Player Episode Panel Implementation Plan

> **For agentic workers:** Use executing-plans inline; the user's direct apply and no-tests/manual-acceptance workflow override additional approval, test and commit gates.

**Goal:** 独立播放页 40% 宽、全高沉浸式右侧选集，保持详情页行为。

**Architecture:** 提取现有分页与视口恢复为共享 Compose controller；详情页继续用原组件，播放页独立 Dialog、导航和 Item，业务回调不变。

**Tech Stack:** Kotlin、现有 Jetpack Compose、Media3。

**Spec:** `docs/superpowers/specs/2026-12-11-player-episode-panel-design.md`

## Global Constraints

当前分支本地修改；不增加依赖，不提交、不推送、不清数据，不运行自动化测试；只编译并在确认 realme 在线后覆盖安装。

## Review Focus

- 当前集变化、剧集刷新、跨区间滚动后重新打开：共用恢复规则，不能误绑剧集身份。
- 空剧集与长标题：无越界，标题完整语义，触摸目标至少 48dp。
- 系统栏/切口：背景全高、内容安全区，不干扰 Activity 沉浸设置。
- 返回、左侧点击、点集：只关闭选集或切集，不退出播放器，不穿透触摸。
- 详情页：导航、分页、更多菜单、70% 高度保持不变。

## Task 1: Shared paging and independent player presentation

**Files:** 新增 `pages/widgets/EpisodePagerState.kt`、`pages/player/ui/PlayerEpisodePanel.kt`；修改 `pages/widgets/EpisodePicker.kt`、`pages/player/ui/PlayerSheet.kt`、`pages/player/PlayerContent.kt`、`ui/theme/PlayerOverlayTokens.kt`。

**Interfaces:** `rememberEpisodePagerState(contextKey, ids, targetId, browseState, onBrowseChange, columns, inlineNavigation)` 返回 controller，持有 PagerState、各页 LazyListState、导航与列表更新定位标志。`PlayerEpisodePanel` 接收剧集、当前身份、浏览状态与关闭/选集回调及沉浸状态。

- [x] 提取分页状态与导航，原详情展示无改动地接入。
- [x] 独立全屏透明 Dialog，40% 右侧滑入面板，播放器配色，安全区、关闭和返回处理。
- [x] 独立 Tab 和 Item；共用分区/恢复，接入 PlayerSheetHost；移除无用横竖屏样式选择参数。
- [x] 静态审查上述五类输入；运行 `assembleDebug`，要求 BUILD SUCCESSFUL。不运行自动化测试。
- [x] `adb devices -l` 确认 realme；`adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk` 要求 Success；记录哈希与未实测边界。

## Execution record

- 已确认现有 SelectEpisode 会关闭选集并验证 videoId/sourceKey/index；不修改此业务路径。
- 按用户要求沿用当前分支、免测试人工验收流程，不创建 worktree、不提交；由当前会话实施，不派发实现代理。
- 实现后调用一次只读定向复核（不运行测试），范围限定本次文件，不审查先前的整包改动。
- 首次 assembleDebug：BUILD SUCCESSFUL（6s），git diff --check 退出 0；realme RMX3161 / bac2b38a 在线。待复核后安装。
- 定向只读复核发现 RTL 时逻辑 End 会令面板落到左边；已核对 Manifest supportsRtl=true，改为物理右对齐与右侧安全区。其他指定范围未发现有充分证据的缺陷；实际焦点、动画与系统栏仍待人工验收。
- 最终 assembleDebug：BUILD SUCCESSFUL（3s），一条兼容旧系统所用状态栏 API 的弃用警告；git diff --check 通过。realme RMX3161（bac2b38a）覆盖安装 Success，未清数据，未运行测试。
- APK SHA-256：`1f7c2505c6891316c756d50fa2bdafc3a324f48ef484b556a09b69ee99d092ae`。

## 人工反馈修正：窗口全高与左侧圆角

- [x] 只读真机窗口诊断：屏幕 2400×1080，Dialog frame `[58,82][2341,997]`，高 915，fitTypes 仍包含系统栏。不是 Compose 内容 padding 导致。
- [x] 核对实际 Compose UI 1.7 AAR：usePlatformDefaultWidth=false 会用 Configuration.screenHeightDp 测量，并在 layout 后将测量高度写回窗口；Android 31+ 仍使用浮动窗口主题。
- [x] 最小修正：usePlatformDefaultWidth=true 避开旧测量分支，显式 MATCH_PARENT 窗口与 edge-to-edge flags/fitInsets；内容保留安全区。增加物理左上/左下 20dp 圆角，右侧不变。
- [x] assembleDebug（3s）与 diff 检查通过，确认 realme 在线后覆盖安装 Success；不运行自动化测试，窗口效果仍交人工验收。
- 修正版 APK SHA-256：`b6ec6a89bc1840f7d2b9b309c99d2c1be21666068bb3324cefc752488f58061f`。未清数据、未提交、未推送。

## 视觉细化：轻量影院风（用户已批准）

范围：仅 `app/src/main/java/com/icinema/pages/player/ui/PlayerEpisodePanel.kt` 和交付记录。沿用函数签名和共享逻辑；40%/全高/左圆角/安全区均不变。

- [x] 调整页头留白和字重、关闭图标，维持点击面积；Tab 仅在当前项被裁切时滚动，分层留白统一。
- [x] 普通项降亮度，8dp 圆角；当前项暖橙轻底、边框、播放图标；字体对齐和窄屏列数保持可读。
- [x] 静态检查空列表、长标题、当前数字集、窄面板/大字号、主题配色与详情页隔离；仅编译与 diff 检查，不运行测试。
- [x] 确认 realme 在线后覆盖安装，登记 APK 哈希及人工验收边界。

普通项使用 4% 白色叠加播放器面板，当前项 14% 暖橙叠加；当前集文字/图标为暖橙，55% 暖橙边框。数字列宽按现有字体实际测量并预留播放图标，通常四列，大字/长数字自动减少列数。头部和内容使用现有间距令牌。窗口及共用 controller 未改动。

`assembleDebug` BUILD SUCCESSFUL（2s），`git diff --check` 通过，保留一条旧状态栏 API 弃用警告。realme RMX3161（bac2b38a）覆盖安装 Success；未清数据、未运行测试、未提交。APK SHA-256：`fcf332bad6441bc5cfd83e69ca60370b5aaf96ed7a8b6ef713ecfdc5d0725b5e`。视觉、点击、系统栏与字号效果仍待人工验收。
