# Viewing Experience Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 交付找片快、续播直接、播放不自动下载的轻量原生观影应用。
**Architecture:** 复用 Home MVI、详情与 Media3 播放链。页面保持现有包边界；移除多余 Home 数据请求，分开播放缓存和用户主动下载。
**Tech Stack:** Kotlin, Compose Material3, StateFlow, Hilt, Room, Media3；不新增依赖。
**Spec:** `docs/superpowers/specs/2026-12-08-viewing-experience-design.md`

## Global Constraints

- 只在当前 main 分支工作，保留本轮开始前所有未提交域名迁移代码；不创建 worktree。
- 不提交或推送代码，不安装新依赖，不清理应用数据、不迁移 Room schema。
- 真机先 adb devices，仅使用在线设备；不得启动、停止或重启模拟器。
- 日常页面跟随系统明暗主题；播放器深色；不把不真实的数据能力呈现为热搜、账号或智能推荐。

## Review Focus

- 搜索连续提交、清空和分页迟到响应不得恢复旧结果或覆盖正在编辑的输入。
- 无观看历史、海报失败、网络失败时主页仍可搜索并有正确空态/重试。
- 续播保留 videoId/sourceKey/episodeIndex；从历史页返回后首页刷新，不展示已删除记录。
- 播放不创建下载任务，现有用户主动下载、缓存命中和投屏代理不被破坏。
- 明暗主题、窄屏、大字体、横屏播放器下交互可达，控件不能被系统栏遮挡。

## Task 1: 搜索状态安全与回归测试

**Files:** `HomeReducer.kt`, `HomeContract.kt`, `HomeViewModel.kt`, `app/src/test/java/com/icinema/pages/home/HomeReducerTest.kt`
**Interfaces:** 保持 Home UiIntent；SearchLoadFailed 增加 query，异步结果必须对应当前 query。
- [x] 写并运行测试：旧 query 成功/失败忽略、新 query 清旧结果、响应不覆盖输入编辑。
- [x] 修改 reducer/query job 生命周期，运行本地 HomeReducerTest → PASS。

## Task 2: 首页、搜索、片库与主题

**Files:** `ui/theme/Theme.kt`, `pages/home/**`, `app/src/androidTest/java/com/icinema/pages/home/ViewingExperienceTest.kt`
**Interfaces:** HomeTab 旧枚举名称保留，标签变首页/搜索/片库；VideoGrid 增加 header slot；首页续播使用原三参数 callback；HomeShell 去掉规则与排序 callback。
- [x] 先写 Compose 场景并在在线真机运行，确认首页续播与片库入口等测试在旧版本失败。
- [x] 清理推荐/热搜状态与请求，重做三页与海报，修复虚假收藏入口，按主题更新系统栏。
- [x] 支持首页恢复时刷新历史，更新 preview；运行 JVM 与 Compose 测试。

## Task 3: 详情与播放器交互收敛

**Files:** `pages/detail/ui/DetailHeroSection.kt`, `DetailContent.kt`, `DetailPlaybackSection.kt`, `pages/player/ui/PlayerSurfaceSection.kt`, `PlayerActivity.kt`, `ViewingExperienceTest.kt`
**Interfaces:** 详情播放仍调用 `(sourceKey, episodeIndex)`；Hero 增加 hasPlaybackHistory；源选择从 Hero 移到播放区域，简介独立展开。
- [x] 先写详情主动作/无播放源禁用/展开简介测试，设备运行确认 RED。
- [x] 实现详情层级；移除显眼广告标记入口；播放器显式深色。
- [x] 运行编译与 Compose 回归。

## Task 4: 播放下载解耦

**Files:** 以独立只读链路核查结果为准，目标 `PlayerViewModel.kt`, `DetailViewModel.kt`, `EpisodeDownloadManager.kt` 的播放入口，相关行为测试。
**Interfaces:** 保留主动 enqueue；普通播放/投屏不创建持久下载任务；沿用代理的按需缓存路径。
- [x] 根据实际链路先写能证明普通播放无下载副作用的行为测试并观察 RED。
- [x] 最小修改调用边界，验证缓存代理与主动下载边界。
- [x] 运行相关测试和完整 test。

## Task 5: 独立审查、真机与交付

**Files:** `docs/acceptance/2026-12-08-viewing-experience.md` 与此计划的执行记录。
- [x] 运行 test、assembleDebug、lintDebug；读取 lint 报告。
- [x] 在线设备 instrumentation 回归；覆盖安装保留数据，实际页面/搜索/播放冒烟与截图。
- [x] 独立 subAgent 审查本轮修改，重要缺陷以 RED→GREEN 修复并完整回归。
- [x] 记录人工验收路径、APK、证据与剩余限制，不宣称未执行的验证。

## 执行记录 / Ledger

- 设计方向由用户认可；用户要求代理全程决定并执行，故不再等待逐项方案批准。
- Ruling: 在当前 main 原地实现，不创建隔离分支且不自动提交 — 遵循项目约束与保护既有未提交改动；代价是交付时需要按文件区分两轮改动。
- 基线：`./gradlew --max-workers=2 test`（JDK17 / Android SDK 环境显式设置）BUILD SUCCESSFUL。
- 设备：2026-12-08 `adb devices -l` 显示 Samsung SM-A175F / RZGL415DRCK 在线；之前 realme 不在线。
- Pre-flight: Task 1 的 query mutation 被 Task 2 搜索页消费；Task 2/3 共享主题和 Compose 测试；Task 4 不改 Task 2 的下载计数接口，只改变任务生成条件。
- Task 1: complete — HomeReducerTest 先观察 5 项失败，再修复并运行 11 项 PASS；完整 test 随 UI 构建通过。
- Task 2/3: Compose 测试在旧版真机运行 9 项、8 项预期失败，证明缺少续播首页、明确搜索入口、片库及详情主按钮等行为；新版 JVM 与 APK 构建成功，设备回归进行中。
- Ruling: 将既有 androidTest Espresso 3.5.1 升至稳定 3.7.0，不增加运行时依赖 — 已在线 API37 模拟器移除了旧测试库反射使用的 InputManager.getInstance，官方 android-test #2507 确认修复版本；代价是测试依赖图更新。真机因安全锁屏无法显示测试页，未改变其锁屏设置。
- Task 2/3: complete — 在线 API37 模拟器运行 ViewingExperienceTest → OK (9 tests)，日志 viewing-ui-espresso37.log。
- Task 4: 4 项隔离行为测试先复现 3 项真实失败（播放创建记录、详情投屏恢复 paused、退出播放暂停主动下载），移除 4 处 ensureForPlayback 与 2 处 pauseBySourceUrl 后全部 GREEN；真实内存 Room 与缓存/HTTP代理，外网由 fixture 隔离。
- Task 4: 补充旧缓存指纹回归，先观察预期失败（应有2段正文却返回3段含广告）；在磁盘 hydrate 后、ready/freeze 前复用 classifyCachedSegment，避免依赖已移除的自动 downloader 补分类。待最终回归。
- Task 5: lint 报告已读：6 Error / 84 Warning；Error 位于既有 NotificationHelper（权限及API26）和 values/themes.xml（API27属性），这些文件本轮未改，不能声称 lint clean。
- Task 5: 独立只读最终审查已委派；Maestro 已打开真实首页并截图，后续继续实际搜索/播放冒烟。
- Task 4: complete — 旧缓存跨清单指纹回归已 GREEN；完整 JVM tests Debug/Release 各66项通过。
- Final review: 独立只读审查发现3项 Important：分页/刷新覆盖输入草稿、投屏接管后无最终释放者、返回详情未刷新最新选源选集；另有分页错误触发无限重试，按实际持续网络消耗提升至 Important。无 Critical。
- Final: fixed 搜索草稿 — paginationPreservesTheNextSearchDraft / refreshPreservesTheNextSearchDraft 两项 RED→GREEN；仅显式搜索提交更新输入，重试/分页/刷新保留草稿。
- Final: fixed 投屏与详情恢复 — 两项投屏生命周期及一项详情刷新测试先观察真实失败，再新增 PlaybackSessionCoordinator 统一记录本地、预热、连接中与投屏占用；最后一个占用者离开才取消对应 origin 的 ingest。详情返回只读最新历史，不重载影片详情。
- Final: fixed 分页失败自动重试 — failedPaginationWaitsForExplicitRetry RED→GREEN；错误和刷新期间停止自动分页。
- Final review gate: 三项 Important 与提升的一项均已在三星真机回归，ViewingExperienceTest + PlaybackDownloadIsolationTest → OK (18 tests)，日志 viewing-review-green.log；当时完整 JVM tests/build 通过。
- Live smoke: Maestro 在三星真机完成真实 API 搜索 WTO → WTO姐妹会详情 → 主按钮开播；已截图记录真实视频画面，返回详情正确变为继续播放。没有修改收藏或清除任何已有数据；正常搜索/观看产生自身的历史记录。
- Live finding: 首个分片下载实测约29秒，gateway共准备约36秒；准备期间缺少反馈。新增准备状态测试和消息展示测试均先 RED，已补 isPreparing 与明确文案，待设备 GREEN。来源带宽不属于 UI 可保证的开播速度。
- Live finding: 日期选集的2列布局挤压标题，图标布局仅32dp。48dp交互尺寸测试先 RED；详情长标题改为单列、图标48dp，短数字集数按可用宽度限制列数，待设备 GREEN。
- Latest device run: 27项中24项通过、3项预期失败（准备状态、准备文案、图标32dp）。随后已修复并通过构建/JVM/lint任务；设备于覆盖测试APK时断开，adb devices为空。最后版本的27项设备回归与新截图尚未执行，不将其标记完成。
- Latest local verification: assembleDebug / assembleDebugAndroidTest / test / lintDebug → BUILD SUCCESSFUL；Debug与Release各66项0失败，lint仍为既有6 Error / 84 Warning。
- Ruling: 保留既有缓存与离线能力，不批量清理历史自动下载记录、不更换代理架构 — 旧记录无来源字段，无法安全区分用户主动任务；代价是历史记录仍需用户自行判断，缓存仍可能预取整集且没有空间上限。
- Final device gate: 设备重新连接后覆盖安装最终APK与测试APK，三星真机运行全部相关用例 → OK (27 tests)，日志 viewing-final-device.log；准备反馈、48dp动作按钮、密集选集、窄屏160%字体、深色、网络失败及全部审查回归通过。
- Task 5: complete — 最终Maestro真实搜索→详情→首页继续观看→片库流程完整通过，截图已检查并保存至 docs/acceptance/assets/viewing-2026-12-08/；验收说明 docs/acceptance/2026-12-08-viewing-experience.md 已更新。Debug/Release各66项通过，APK构建与lint任务成功（报告仍有6项既有错误），git diff --check无误。无未处理Important审查项；真实投屏接收器、完全离线和低版本Android兼容性未宣称通过。
