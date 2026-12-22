# Playback Markers Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在播放器更多入口以图标化临时工具记录片头片尾，并按影视和线路自动跳过。

**Architecture:** 纯 Kotlin 模型和每会话跳转策略负责校验/行为；SharedPreferences 单例存储负责持久化和跨页面 StateFlow 同步。PlayerViewModel 负责播放器意图、时间轴映射和完成记录；共享管理弹窗连接播放器与详情页。

**Tech Stack:** Kotlin / Compose Material3 / Media3 / Hilt / SharedPreferences / Gson / JUnit。

**Spec:** `docs/superpowers/specs/2026-12-21-playback-markers-design.md`

## Global Constraints

- 只在当前分支修改，不提交，不新增依赖，不启动模拟器。
- 按「影视 ID + 播放源 key」保存，同源各集共用；无时间输入框。
- 原始时间轴保存；自动行为只适用于本机播放，投屏保留现有行为。
- 图标沿用 Material，按钮最小 48dp，提供文字/无障碍名称和状态，暗色播放器与主题详情页分别适配。

## Review Focus

- 换集/重试中的旧进度不能覆盖标记身份或触发下一集：策略测试及安装会话门控。
- 保存片尾/主动拖入片尾不应立即跳走：策略测试。
- 标记超过某集实际时长不能导致空播：起播及片尾策略边界测试。
- 退后台/切换输出时恢复暂停意图不能误播放：ViewModel 会话门控及设备验证。
- 损坏存储/写入失败不能污染别的影视线路：编解码测试与设备存储往返测试。

## Task 1: Model, storage and playback policy

**Files:** 新增 `domain/model/PlaybackMarkers.kt`、`data/local/PlaybackMarkerStore.kt`、`pages/player/core/PlaybackMarkerPolicy.kt` 及对应 JVM 测试。

**Interfaces:** `PlaybackMarkerKey(videoId: Long, sourceKey: String)`；`PlaybackMarkerKind.IntroEnd/OutroStart`；`PlaybackMarkers.mark(kind, positionMs, durationMs): PlaybackMarkers?`、`clear(kind)`、`setEnabled(kind, enabled)`、`startPosition(positionMs, durationMs)`。`PlaybackMarkerStore.entries: StateFlow<Map<PlaybackMarkerKey, PlaybackMarkers>>`、`get(key)`、`suspend put(key, markers)`。`PlaybackMarkerPolicy.onSeek(...)`、`onMarkersEdited()`、`shouldAdvance(...)`。

- [x] 写测试：90 秒片头、2580 秒片尾；续播 1200 秒保留；无效/未知时长不跳；隔离键和 JSON 往返、损坏输入；手动拖动、保存豁免、末集和自动连播开关。
- [x] 运行 `:app:testDebugUnitTest`，观察新增类型/行为缺失导致 RED。
- [x] 实现最小模型、原子存储写入和纯会话策略。
- [x] 运行新增测试，确认 GREEN。

## Task 2: Playback integration

**Files:** 修改 `PlayerContract.kt`、`PlayerReducer.kt`、`PlayerChromeUi.kt`、`PlayerViewModel.kt`；扩展 reducer/策略测试。

**Interfaces:** 增加进入/退出标记、保存/清除/启停/撤销意图；UiState/Chrome 携带标记、编辑/保存状态。消费 Task 1 API。

- [x] 写 reducer 测试，验证标记状态更新、选择切换不泄漏编辑状态；运行确认 RED。
- [x] 连接存储、编辑暂停恢复、写入错误和撤销；起播映射和进度片尾判定走现有 prepare/playNext/checkpoint 路径。
- [x] 编译 app、运行 JVM 测试确认 GREEN。

## Task 3: Player tools and detail management

**Files:** 新增 `pages/player/ui/PlayerMarkerTools.kt`、`pages/widgets/PlaybackMarkerManager.kt`；修改 `PlayerSettingsDialog.kt`、`PlayerSurfaceSection.kt`、`DetailContract.kt`、`DetailReducer.kt`、`DetailViewModel.kt`、`detail/ui/DetailContent.kt`；新增定向 Android UI/存储测试。

**Interfaces:** 更多入口在关闭侧栏前发出进入编辑意图以捕获暂停位置；工具栏消费 Task 2 状态/意图；共享管理组件传递 kind/启用值，详情意图携带影视/线路身份。

- [x] 写 UI 测试：更多入口而非常驻按钮、48dp 图标/短标签、保存/撤销/退出路由、详情管理和单项开关；存储进程重建式往返隔离。
- [x] 编译测试观察缺失 UI 导致 RED；实现 UI 和详情存储订阅。
- [x] 运行 `test`、`assembleDebug`、`compileDebugAndroidTestKotlin` 与定向 connected 测试（先 `adb devices`）。
- [x] 独立只读 review，修复重要问题并验证，记录结果。

## Progress / rulings

- 初始工作区干净。用户 apply 表示直接执行已讨论方案；本计划兼作执行记录，不另建 worktree/提交（仓库约束优先）。
- 基础 JVM 测试已通过；命令需设置 JAVA_HOME 与 `-Dorg.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`，不改系统配置。
- Task 1 → Task 2/3 共享 key/模型/store；Task 2 → Task 3 共享 intent/state；无接口冲突。
- Task 1 complete：13 个新 JVM 测试 RED→GREEN，全套 `:app:testDebugUnitTest` 通过。项目传递依赖的 Gson 版本不支持静态 parseString，使用既有版本的 JsonParser.parse，不升级依赖。
- 设备测试基线已失败（既有 HLS 广告识别依赖改动未同步测试构造器）。临时 Gradle init 源码过滤未能覆盖 Kotlin Android variant 源集；最终同步受影响 fixture 的构造参数，未改旧断言或生产 HLS 行为，全套 Android 测试代码已可编译。不使用临时过滤配置交付。
- Task 2 complete：reducer 测试缺失 marker state/mutation 的编译 RED 后，实现播放器连接并通过 JVM 全套；沿用现有播放身份、完成记录和选集路径。
- Task 3 complete：更多侧栏入口、临时暂停标记工具（含 ±1 秒、撤销、管理和完成）、详情页单项启停/清除已实现。标记写入后才发布保存状态，播放器与详情订阅同一存储。
- 首轮设备测试 7/10 通过。3 项播放 fixture 失败因纯 AAC 资源进入视频 inspection 后等待不存在的首帧/Surface；新增用例明确使用 separate audio rendition 的真实音频时钟路径，保留生产视频首帧检查。修正 fixture 后 4/4 播放集成用例通过。
- 独立只读审查（ses_d6911af83ffeJCNJ1f9igXr5E6）发现两项 P2，均核实并补复现测试：
  - 下一集准备失败后重试，上一集 edited/advanced 状态可能泄漏：`failedNewEpisodePreparationDoesNotCarryThePreviousMarkerExemptionIntoRetry` RED→GREEN。将新逻辑选集的策略重置提前至准备入口；同集重试继续保留该集状态。
  - 非 inspection seek 缓冲时可保存未就绪画面：`markerCannotBeSavedWhileSeekIsBuffering` 与 `bufferingDisablesBothMarkerActions` RED→GREEN。UI 禁用缓冲中的保存入口，VM 对进入和保存均检查 STATE_READY。
- 最终验证（2026-12-21）：`./gradlew test assembleDebug :app:compileDebugAndroidTestKotlin` 成功；Debug/Release 各 168 个 JVM 测试，零失败；`git diff --check` 通过。
- 用户授权安装 Debug/测试 APK 后，在已连接 SM-A175F 上定向运行新增 UI、存储、9 项 marker 播放集成和原播放器无障碍回归，共 25/25 通过。中途两轮 UI 因设备 Dozing/锁屏失败；经 dumpsys 定位并请用户自行解锁后，全套通过，未修改锁屏/电源设置。
- 额外检查 `./gradlew lint` 未完成：`:app:lintAnalyzeDebugUnitTest`、`:app:lintAnalyzeDebugAndroidTest` 在 Kotlin FIR/UAST 分析器内部崩溃（含原 ExampleInstrumentedTest.kt），未升级或绕过工具链。
- 未验证项：真实视频 inspection/TextureView 首帧路径中的完整标记交互；跨页面同键并发编辑；真实系统磁盘写入失败导致 SharedPreferences 内存快照变化（目前失败测试注入 commit=false）。不宣称已覆盖这些场景。
- 交付保留当前分支全部改动，未提交、未推送；自动标记行为仅本机播放，投屏保持既有行为；不新增依赖或数据库迁移。
