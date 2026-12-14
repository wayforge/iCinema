# iCinema 产品 UI 重设计实施计划

> **For agentic workers:** 使用 subagent-driven-development 或 executing-plans，按任务推进并记录验证。用户已于2026-12-11授权将已确认原型完整迁移到Android；不再限于设计交付。

**Goal:** 在保留实际观影能力和用户数据的前提下，把全应用重设计为“银幕灰 × 放映橙”，并形成独立、完整、可复用的产品 UI 系统。

**Architecture:** 保留单 Gradle 模块 `:app`，以 `com.icinema.ui` 的 theme / brand / components / preview 形成包边界。统一现有 `iCinemaTheme`，页面与播放器业务层继续拥有模型适配、状态机和回调；共享组件只收展示数据和回调。

**Tech Stack:** Kotlin 2.0.21、Compose BOM 2024.09.00、Material3、Media3 1.2.0、Coil 2.5.0。使用现有依赖，不安装 Web 样式或图标库。

**Spec:** [产品 UI 总纲](../specs/2026-12-10-product-ui-design.md)、[逐页规范](../../design/icinema/screens.md)、[模块契约](../../design/icinema/ui-system-contract.md)、[HTML 原型](../../design/icinema/prototype.html)。

## Global Constraints

### 实施前最佳实践校准（2026-12-11）

- 先保留原型信息层级，再用Compose原生语义、可增长布局与真实窗口约束实现；HTML像素不是固定Android高度。详情最新96×144海报、单行轻量播放与紧凑选集优先于旧总纲数值。
- 完成状态只能来自真实历史数据；若既有状态未提供，沿历史链补只读映射，不凭百分比、文案或当前选中集猜测，不新增数据库字段。
- 当前分支main为用户指定工作区，按仓库要求只在当前分支修改，不建worktree、不提交。保留既有未跟踪`.DS_Store`。
- 本机JDK17已存在，但Gradle未自动识别；所有验证用`JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`及`-Dorg.gradle.java.installations.paths=同路径`，不改构建目标或安装依赖。
- 已连接实体设备；仪器化测试先检查设备，不清数据、不启动模拟器。真实在线片源/电视的不可用项如实列出。
- 测试路径校准：FoldedFilmBrandAssetTest是androidTest，不是JVM测试。为颜色与布局补纯JVM断言；设备覆盖负责真实资源与Compose命中/语义。
- 公共UI只抽取本次消费的原语，合并过短文件，禁止空壳抽象；各阶段未完成不得写成已验收。
- 只读链路复核确认：DetailViewModel已有completed推进逻辑但UI丢失时间；直接暴露真实恢复信息，不重复写解析器。任意集投屏当前会改选中项且打开菜单提前prepare，需改为不可变pending目标、确认才prepare、独立active目标，避免干扰现有电视媒体。
- EpisodePickerSupport现有分类仅采样30项且容忍20%长名；改为完整数据判断，确保任何长标题都能完整显示。原范围算法接收列表位置，调用前必须从原index转换。
- PlayerViewModel现有恢复抛弃30秒内/95%以上未完成记录；与真实completed语义冲突，按有效未完成position恢复（范围钳制），独立回归验证，不更改持久化结构。

- 旧青绿配色不再是设计约束；目标 primary：日间 `#A84218`，夜间 `#FFB38A`；background：日间 `#F7F5F0`，夜间 `#111214`。
- 保留系统日夜主题、Logo 几何、三个 Tab、现有 Activity 与竖屏 / 横屏方向策略；同步平台品牌颜色，不另建主题入口。
- 禁止改播放 / 下载 / 投屏 / 过滤 / 缓存算法和存储实体；禁止重建数据库、清除用户数据、改 taskId / sourceKey / episode.index 身份。
- UI 组件不引用 pages、cast、业务模型、ViewModel、Repository、Room、ExoPlayer；只有图片原语可用现有 Coil。
- 所有独立点击目标至少48 × 48dp；标准主按钮minHeight56dp，详情信息区compact变体minHeight48dp；字号验证1.0 / 1.3 / 2.0。
- 只在当前分支工作，先检查并保护已有修改；不自动提交、推送、安装或升级依赖。
- 设备操作先 `adb devices`；无 `device` 则停止设备相关验证并记录缺口，不启动 AVD。
- 原型的验收控制栏、假影片 / 海报、模拟电视和演示容量不能进入实际产品。

## Review Focus

1. 混合 HLS / 非 HLS 以及稀疏剧集索引：选中与回调必须使用原 identity，不能按网格位置重编号；Task 4 保留并运行 VideoTest / EpisodePickerSupportTest，并补 UI 点击断言。
2. 360dp + 2.0 字号 + 超长片名 / 剧集名：布局应增高、减列而非截掉主操作；Task 2/4/5 的 Compose 测试覆盖。
3. 离线且有旧内容 / 仅部分缓存：不能变成全屏错误、假完整下载或错误的 taskId；Task 3/5/6 复用离线与下载隔离测试。
4. 日间主题播放纯白视频：恒暗覆盖层、文字遮罩与模态主题应分别正确；Task 6 做亮背景覆盖层测试和手动检查。
5. 删除、清空、分类未保存返回和模态焦点：视觉迁移不能改变后果或造成误触；Task 5 的回调断言和 Task 6 的焦点检查覆盖。

## 文件与接口约定

源码统一前缀 `app/src/main/java/com/icinema/`；测试前缀分别为 `app/src/test/java/com/icinema/` 和 `app/src/androidTest/java/com/icinema/`。各 Task 在下列相对路径下修改，完整目录见模块契约。

公共 API 的建议类型：

```kotlin
// theme/ICinemaTokens.kt
@Immutable data class ICinemaSpacing(
    val xxs: Dp = 4.dp, val xs: Dp = 8.dp, val sm: Dp = 12.dp,
    val md: Dp = 16.dp, val pageCompact: Dp = 20.dp,
    val lg: Dp = 24.dp, val xl: Dp = 32.dp, val xxl: Dp = 48.dp
)

// theme/ICinemaThemeExtensions.kt
object ICinemaDesign {
    val spacing: ICinemaSpacing @Composable @ReadOnlyComposable get
    val sizes: ICinemaSizes @Composable @ReadOnlyComposable get
    val motion: ICinemaMotion @Composable @ReadOnlyComposable get
    val statusColors: ICinemaStatusColors @Composable @ReadOnlyComposable get
    val playerOverlay: PlayerOverlayTokens @Composable @ReadOnlyComposable get
}

// 这些是签名示意，访问器主体由实施者编写。
// ui 模块内统一布局策略：宽度是扣除外部安全区后的可用窗口宽度。
fun posterColumnCount(availableWidth: Dp, gutter: Dp, fontScale: Float): Int
```

`ICinemaSizes` / `ICinemaMotion` / `ICinemaStatusColors` / `PlayerOverlayTokens` 的字段与值以模块契约第 4 节为准；使用 @Immutable / CompositionLocal，不添加全局可变主题单例。Material3 shapes 统一传入主题；产品专用 shape 在同一来源扩展。

## Task 1：主题、品牌桥接和布局基础

**Files:** 修改 `ui/theme/Theme.kt`、`Color.kt`、`Type.kt`；创建 `ICinemaTokens.kt`、`ICinemaThemeExtensions.kt`、`PlayerOverlayTokens.kt`；修改 `app/src/main/res/values/colors.xml`、`values-night/colors.xml`。新增 JVM `ui/theme/ICinemaLayoutPolicyTest.kt` 与必要颜色可读性测试；扩展已有 `ui/brand/FoldedFilmBrandAssetTest.kt`。

**Interfaces:** 消费现有 `iCinemaTheme(darkTheme: Boolean, content: @Composable () -> Unit)`；产出同一入口、`ICinemaDesign` 和 `posterColumnCount`。既有 Activity 不必更换主题函数名。

- [ ] 记录当前主题和品牌测试基线；检索 Color.kt / Type.kt 的所有引用，确认模板定义是否仍被使用。
- [ ] 先写有意义的布局边界测试：360dp/20dp/1.0 得 2 列，412dp/20dp/1.0 得 3 列，360dp/20dp/2.0 得 1 列。定义 availableWidth 先扣外部 inset、函数内部扣左右 gutter，避免重复扣减。
- [ ] 运行 `./gradlew testDebugUnitTest --tests 'com.icinema.ui.theme.ICinemaLayoutPolicyTest'`，新逻辑未存在时应失败；实现总纲列数公式与字体阈值，再运行同命令应通过。
- [ ] 把完整浅深配色 / Typography / shapes 放入唯一主题来源，安装扩展令牌；Material3 未列角色按相同角色语义补全并校验，禁止默认紫色。
- [ ] 同步 brand_primary、brand_fold、app_window_background；只改必要颜色引用，不重绘已验证的 Logo 路径，不增加启动动画。
- [ ] 为实际文字 / 背景角色计算并断言普通文字 ≥4.5、关键边界 ≥3；扩展既有品牌资产测试确保 XML / Compose 日夜配色对应。
- [ ] 运行 `./gradlew :app:compileDebugKotlin` 和相关 JVM 测试，均 exit 0。设备品牌测试在 Task 7 有连接设备时运行。

## Task 2：共享组件与组件样板

**Files:** 创建模块契约第 2 节的 `ui/components/` 文件、`ui/preview/ICinemaComponentCatalog.kt`、`ICinemaPreviewData.kt`；增加设备测试 `ui/ICinemaComponentsTest.kt`。

**Interfaces:** 消费 Task 1 的主题与令牌。产出以下可组合接口的等价实现（所有可点击组件支持 enabled，默认 true）：

```kotlin
@Composable fun ICinemaPosterCard(
    title: String, imageUrl: String?, metadata: String?,
    onClick: () -> Unit, modifier: Modifier = Modifier
)
@Composable fun ICinemaMediaRow(
    title: String, subtitle: String?, imageUrl: String?, onClick: () -> Unit,
    modifier: Modifier = Modifier, progress: Float? = null,
    trailing: (@Composable () -> Unit)? = null
)
@Composable fun ICinemaPrimaryButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    supportingLabel: String? = null, enabled: Boolean = true,
    variant: ICinemaButtonVariant = ICinemaButtonVariant.Standard
)
enum class ICinemaButtonVariant { Standard, Compact }
```

其余 TopBar / Scaffold / 状态消息 / 标签 / 进度的输入按模块契约第 5 节，不复制业务类型。

- [ ] 在 Compose 测试中先断言：360dp + 2.0 字号时长标题和长主按钮不越界；二级页返回图标24dp视觉框与内容边缘对齐、标题相对窗口居中，左右操作各保留48dp命中；媒体行 trailing 点击只触发 trailing 回调；icon action 有名称；disabled 不触发。运行设备测试需先确认设备。
- [ ] 实现不依赖业务模型的公共组件；按钮自增高，媒体行减少重外框，海报比例 2:3，选中态提供语义与非颜色提示。
- [ ] 复用现有 PosterArt 图片能力但清理反向依赖；占位不发额外网络请求，无图片仍保留片名。
- [ ] 做组件样板：日 / 夜、加载 / 空 / 失败、48dp 命中、选中 / 未选中、长文本、1.0/1.3/2.0 字号。以静态参数预览，不构造 ViewModel。
- [ ] `./gradlew :app:compileDebugKotlin` exit 0；有设备时相关 Compose 测试通过，截图可人工对照原型。

## Task 3：首页、搜索与片库外壳

**Files:** 修改 `pages/home/HomeShell.kt`、`components/PageHeader.kt`、`HomeBottomNavigation.kt`、`PosterCard.kt`、`VideoGrid.kt`、`EmptyState.kt`、`discover/CategoryBar.kt`、`DiscoverPage.kt`、`ResumeWatchingSection.kt`、`search/SearchInput.kt`、`SearchPage.kt`、`SearchSuggestionSection.kt`、`mine/MinePage.kt`。扩展 `pages/home/ViewingExperienceTest.kt`。

**Interfaces:** 保持 HomeShell / HomeContract 事件及参数不变；业务对象只在这些 feature 适配，调用 Task 2 的展示组件。

- [ ] 先补行为回归：普通海报进入详情；续看传原 sourceKey/episodeIndex；底部搜索不强制弹键盘而首页搜索捷径聚焦；有旧内容刷新不清空。保留已有 reducer 逻辑测试。
- [ ] 用新页头、下划线分类、重点续看和共享网格实现首页；网格使用 Task 1 列数策略，保持 Lazy keys、分页和横向分类状态。
- [ ] 搜索迁移同一海报卡与状态家族，保留 input/query、IME 搜索、最近打开与关键词历史的独立清除语义。
- [ ] 片库改为平整入口行；不新增账户、会员、假统计或手动主题设置页。
- [ ] 复用 `HomeReducerTest` 并运行 `./gradlew testDebugUnitTest --tests 'com.icinema.pages.home.HomeReducerTest'`；编译通过。有设备时运行 ViewingExperienceTest，验证离线 / 空态 / 长标题。

## Task 4：详情、选源选集与投屏布局

**Files:** 修改 `pages/detail/ui/DetailContent.kt`、`DetailOverview.kt`、`DetailPlaybackSection.kt`、`DetailComponents.kt`；修改 `pages/widgets/EpisodePicker.kt` 外观；按需修改 `cast/ui/CastControls.kt`；扩展 `pages/LibraryExperienceTest.kt` 或新增 `pages/detail/DetailUiTest.kt`。

**Interfaces:** 维持 `onOpenPlayer(sourceKey, episodeIndex)`、既有intents与投屏回调。按[V1.3 App交接](../../design/icinema/episode-panel-v1.3.md)：共享内容输出onPlay/onMore，主体调用既有SelectEpisode+onOpenPlayer；更多捕获独立目标，不借切换当前集完成下载/投屏。

- [ ] 先测稀疏index、零源及独立命中：如[0,3,8]第三项主体一次播放8，更多只捕获8、不播放、不写历史；菜单下载/投屏仍携带原sourceKey/8，不改变已有电视媒体。
- [ ] 96×144dp海报与信息区compact播放 → 两行简介 → 最多三行选集。compact使用48dp低强调胶囊与主色播放圆标，时间同行，无进度保留槽位，移除重复“从头播放”；同字号有无历史下方位置稳定。完整简介用弹层。
- [ ] 从既有历史链映射源/index/position/completed；未完继续、已完优先下一有效条目、末集不循环；不改数据库或凭百分比猜完成。
- [ ] 所有菜单目标捕获videoId/sourceKey/index，不靠后续可变selected值；投屏取消/切换影片时丢弃过期准备结果。成功投屏保留独立active身份供广告跳过，不从已关闭的pending目标回退到本机选中集。
- [ ] 取消详情切源UI，沿用过滤后video.playSources和既有恢复结果；零条禁用。播放器原选源保留，不把多源误当只有一条。
- [ ] 共享EpisodePicker内容：单集行/少量网格/长名列表，主体和⋮各48dp以上；长列表三行预览+全部入口。复用范围helper与Lazy稳定key，首次续看50附近，首/末/续看导航，同上下文关闭重开保留浏览。
- [ ] 共享内容分别装进竖屏近全屏Sheet/横屏右侧面板；菜单、焦点、滚动和新播放目标重定位规则按交接测试。360dp/2.0和短横屏关闭、末集、更多均可达。
- [ ] 使用 Scaffold / Column 明确给投屏 mini controller 预留高度，普通投屏模态跟随全局主题。
- [ ] 运行 `./gradlew testDebugUnitTest --tests 'com.icinema.domain.model.VideoTest' --tests 'com.icinema.pages.widgets.EpisodePickerSupportTest'`。有设备时断言无 source 禁用、菜单动作与末尾剧集可达。

## Task 5：收藏、历史、下载、分类与高级工具

**Files:** 修改 `pages/widgets/LibraryComponents.kt` 为兼容转发；修改 `pages/favorite/FavoriteActivity.kt`、`history/HistoryActivity.kt`、`download/DownloadActivity.kt`、`category/CategoryScreen.kt`、`player/adfilter/HlsAdFilterActivity.kt`、`HlsAdClipPreviewActivity.kt`；复用 `pages/LibraryExperienceTest.kt`、`category/CategoryScreenTest.kt`、`download/DownloadLifecycleTest.kt`。

**Interfaces:** 保持各 Content 的 UiState / onIntent 参数以及 task.can* 判定；不新增存储字段和规则匹配逻辑。

- [ ] 用回调断言锁定：历史行进入详情；取消删除不调用删除；移除任务不会触发清空缓存；分类 dirty 返回需确认且全不选可以保存；错误规则表单保留输入。
- [ ] 收藏 / 历史迁移媒体行；不擅自增加批量取消收藏或改变历史点击行为。
- [ ] 下载任务采用平整分组，使用真实状态和能力，明确部分缓存与完整下载；保留无自动容量上限说明和清空后果。
- [ ] 分类整行 Switch 单一点击语义；操作在窄屏重排；保留未保存退出确认。
- [ ] 规则页迁移表单、确认和技术文本折行；片段预览使用同一播放器覆盖色。移除 / 清空等继续按已有安全确认。
- [ ] 编译并运行相关 JVM 测试；设备连接后运行上列既有设备测试。离线与大字体分别截图，不以成功态推断。

## Task 6：播放器覆盖层与可访问性

**Files:** 修改 `pages/player/ui/PlayerSurfaceSection.kt`、`PlayerSheet.kt`、`PlayerContent.kt`、`PlayerActivity.kt` 与按需 `cast/ui/CastControls.kt`；复用 `PlayerChromeUi.kt` 的结构边界；新增 `pages/player/PlayerControlsAccessibilityTest.kt`，保留 `PlayerSwitchingTest.kt`、`PlaybackDownloadIsolationTest.kt`。

**Interfaces:** `PlayerSurfaceSection` 保留 chrome / progress / player / onBackClick / onIntent / modifier，新增 feature 级 `onOpenAdFilter: () -> Unit`，由 `PlayerContent` 转发至 `PlayerActivity` 调用既有 `HlsAdFilterActivity.start(context)`；修改全部调用点和预览。播放器仍在 feature 包，使用 `ICinemaDesign.playerOverlay`。手势 / timeline 仍发既有 intents。

- [ ] 先写语义与回调测试：播放 / 暂停、上一集 / 下一集、±10s 有名称；时间轴可经 setProgress 调整；拖拽结束回调次数不增加。纯白替身视频背景下控制带存在固定最小遮罩。
- [ ] 实施恒暗覆盖色，主按钮与时间轴改为夜间放映橙；阴影 / 遮罩不使用全局日间 surface 覆盖视频。
- [ ] 控制、设置、续播提示在短横屏和 2.0 字号下不重叠；48dp 时间轴命中区；设置可滚动。不要把 progress 合并进 chrome。
- [ ] 增加播放器直接“选集”入口，设置内保留选源/选集；到现有PlayerSheetHost接共享内容与横屏侧壳。同集不重置进度，新集即切换并收起。保留广告过滤Activity入口并测试确实可达。
- [ ] 投屏设备面板、mini controller 统一样式，仍依据真实 CastState；普通模态跟随系统主题。
- [ ] HomeActivity现有CastMiniControllerHost浮在HomeScreen外且固定bottom84dp，可能遮挡列表/键盘。将真实CastState控制器放入HomeShell占位布局（bottom slot或Column），不重复系统/IME inset，回归末行和搜索键盘可达。
- [ ] 编译；运行相关 PlayerReducerTest / 播放回归。设备上分别检查浅深主题、白色视频、字幕、拖拽、恢复前台、离线、下载任务打开与真实投屏可用条件；缺真实电视则注明未验证。

## Task 7：模块自说明、迁移收口与验收

已知启动兼容性补充：当前lint发现NotificationHelper.createChannel在Application无条件调用API26，minSdk24可能启动崩溃；notifyUpdate缺API33权限检查且无权限声明，当前未被业务调用。添加版本guard和安全拒绝路径，不增加权限/通知功能。themes.xml的windowLightNavigationBar移动到v27资源，保持旧版本安全。补测试、验证lint对应错误消失；禁止借此清理其他无关警告。

**Files:** 创建 `app/src/main/java/com/icinema/ui/README.md`；更新组件 catalog；新增实施验收记录到 `docs/acceptance/`（不得覆盖本轮设计验收报告）。仅删除确认无引用且属于本次迁移的重复样式定义。

**Interfaces:** 后续 AI 从 ui/README 能找到“改主色、字阶、海报、按钮、播放器遮罩”的单一入口；兼容旧组件入口需明确状态。

- [ ] 检查 `ui/` 对业务包的 import，要求 0 个反向依赖；检查已迁移页面的 Color(0x…)、独立 TextStyle、重复圆角和手写选中透明色，逐项迁移或记录合法例外（如预览颜色 / Canvas 画面）。
- [ ] 编写模块 README、令牌索引、组件使用和迁移说明。包括平台 XML 色值同步，以及普通主题与播放器覆盖层区别。
- [ ] 运行 `./gradlew test`、`./gradlew assembleDebug`、`./gradlew lint`；阅读 lint 报告，不因 lint 不 abort 而声称零问题。记录既有基线与新增问题。
- [ ] 执行 `adb devices`。有 device 才运行 `./gradlew connectedAndroidTest`；按项目授权安装 / 设备策略执行。无 device 不启动模拟器，记录哪些测试仅编译或未运行。
- [ ] 按 screens.md 第 14 节验证真实 Android；360/412/768 可用窗口、1.0/1.3/2.0 字号、日/夜、离线 / 空 / 失败、所有 11 个界面逐项留证。浏览页面维持竖屏，播放器横屏。
- [ ] 复核 Logo / 系统启动 / 首页日夜过渡；对比新原型的视觉层次，差异要解释，不能只验主题色。
- [ ] 最终报告包含：迁移覆盖表、模块入口、命令和退出码、截图、真实设备 / 片源 / 电视验证范围、未验证项、已有工作区改动保护情况。不自动提交或推送。

## 计划自检

- 总纲的定位 / 配色 / 排版 / 动效 / 适配由 Task 1–3 覆盖。
- 11 个界面和投屏 / 菜单由 Task 3–6 覆盖；不要求修改数据层实现来适配假 UI。
- 独立 UI 模块与迁移边界由 Task 1、2、7 覆盖。
- 五类高风险输入均有归属任务与具体断言；实际测试结果留待实施阶段，不在设计交付时勾选完成。
