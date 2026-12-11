# iCinema 搜索页 Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans to apply the approved prototype. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 应用搜索页原型，支持无自动键盘的影片与关键词回访。

**Architecture:** SearchPage 复用 `PosterCard` 和 `VideoGrid`。`HomeViewModel` 区分搜索结果与其他详情入口，独立偏好存储提供最近影片列表。

**Tech Stack:** Kotlin、Compose、Hilt、SharedPreferences、Gson、JUnit。

**Spec:** `docs/superpowers/specs/2026-12-09-search-tab-design.md`

## Global Constraints

- 在当前工作区实施，不提交；不变更 Room 版本或用户手机数据。
- 原搜索结果、关键词历史、详情导航及首页主题继续工作。

### Task 1: 搜索页与影片历史

- [x] 补上搜索 Tab 不主动聚焦、点击海报、影片清空后保留关键词的 Compose 回归。JVM 检查覆盖最近影片去重、六项上限及卡片快照。
- [x] 在 `data/local/RecentSearchVideoStore.kt` 用独立 SharedPreferences 保存卡片资料，按顺序更新最多六项。`HomeViewModel` 暴露列表，搜索结果打开详情时写入。最近打开和发现页继续走普通详情入口。
- [x] 在 `pages/home/search/` 更新输入框、历史网格、空态与结果返回入口，在 `HomeShell.kt` 和 `HomeScreen.kt` 接通回调。
- [x] `./gradlew test :app:assembleDebug :app:assembleDebugAndroidTest` 和 `git diff --check` 通过。真机 UI 未运行。
