# 全应用视觉一致性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 统一片库二级页与详情，排除不支持播放的线路并保护续播身份。
**Architecture:** 复用Compose Material3主题和共享页头/媒体行/空态；Video统一提供HLS可播放源，UI以原剧集身份传递操作、以列表位置分页。
**Tech Stack:** Kotlin、Compose、JUnit、Android instrumentation。
**Spec:** ../specs/2026-12-08-ui-consistency-design.md

## Global Constraints

当前分支修改，不提交、不清数据、不改schema、不启动模拟器、不添加运行时依赖。用户已委托设计及执行，不另设确认关卡。

## Review Focus

- 非HLS夹在可播放剧集中，索引和续播身份不能改变。
- 空白源名不能导致后续URL分组错位。
- 大字体窄屏下清空、单集操作、分类开关可达。
- 无HLS源时主操作禁用且有明确空态。
- 投屏浮层不遮最后内容，停止仍保留原生命周期行为。

### Task 1: HLS能力边界
Files: domain/model/Video.kt、PlaySource.kt，detail及player的剧集读取，widgets/EpisodePicker.kt；test/domain/model/VideoTest.kt。
- [x] 写URL真假HLS、分组对齐、保留稀疏索引与相邻剧集测试并观察RED。
- [x] 实现HLS筛选，所有选集按身份查找、范围按位置，更新详情与播放器上下集及canPlayNext。
- [x] 相关JVM测试GREEN。

### Task 2: 一致的片库二级页
Files: pages/widgets/LibraryComponents.kt；favorite/FavoriteActivity.kt、history/HistoryActivity.kt、download/DownloadActivity.kt、category/CategoryActivity.kt。
- [x] 根据独立页面审查统一页头、海报行、空态、间距与容器；保留所有数据操作及破坏性确认。
- [x] 下载删除面向开发者统计文案，状态与播放/暂停/继续保留；窄屏操作可换行。
- [x] 编译检查并增加直接相关的页面交互回归。

### Task 3: 详情与共享交互
Files: pages/detail/ui/DetailContent.kt、DetailOverview.kt、DetailPlaybackSection.kt、widgets/EpisodePicker.kt、ui/theme/Theme.kt。
- [x] 重新组织详情信息区、主按钮、准确线路及选集；统一表面/圆角，减少重复文字，保证附加操作可发现。
- [x] Compose测试覆盖无HLS及混合剧集操作、简介和窄屏大字体；设备运行。

### Task 4: 验收与交付
- [x] 完整test、assembleDebug、assembleDebugAndroidTest、lintDebug及diff检查；读取结果。
- [x] 独立只读审查并修复Important缺陷。
- [x] 在线真机测试与二级页/详情截图；更新验收文档及APK链接。

## Ledger

- Ruling: 沿用用户已授权的当前分支和自主设计，不重复请求设计批准，不创建worktree或提交 — 保护现有两轮修改与已安装数据。
- Ruling: 将独立的片库二级页实现委派给单一agent，其写入范围与主会话的详情/领域/播放器互斥 — 多页实现量较大，边界明确；由主会话统一编译、设备测试和最终审查。
- Pre-flight: Task1向Task3提供带原始episode.index的过滤PlaySource；详情和播放器必须按身份查找，范围按过滤列表位置。Task2向Task3提供LibraryTopBar(title,onBack,actions)，其余页面组件互不依赖。
- Task1 RED: VideoTest四项全部预期失败；PlayerReducerTest稀疏索引下一集用例预期失败。日志 ui-consistency-red.log / ui-sparse-reducer-red.log。
- Task3 RED: 真机新增两项显示过滤用例均失败（网页源仍可播放、网页集仍显示），日志ui-consistency-device-red.log。
- Task1 GREEN: 领域HLS、空源分组对齐、稀疏编号及下一集测试通过；真机filteredEpisodesKeepTheirSavedIdentityAndAdjacentPlayback和completedHistorySkipsUnsupportedEntriesWithoutChangingDownloadIdentity均通过，覆盖上下集与主动下载的原始身份。
- Task2 RED→GREEN: 分类保存前/加载中真实偏好由[9]被覆盖[]已复现；门控修复后相关设备测试通过，JVM reducer的3项RED亦GREEN。单条历史/下载移除和全清的确认、窄屏大字体下载操作均通过。
- Task3 RED→GREEN: 有结果搜索抢焦点已真机复现并修复；完整52项设备测试中51项通过，仅tab滚动恢复失败。日志ui-regression-device.log，第66行断言证明滚动到影片39→切片库→回首页后不可见，已添加SaveableStateHolder，待最终GREEN。
- UI audit: 分页去掉重复3张完整骨架；空态增加图标和下一步；底部文字恢复正常对比；日期选集去掉重复播放图标，保留48dp投屏/下载，添加选中语义。
- Final review: 独立只读审查无Critical/Important，1项Minor为单线路未显示名称，已用现有副标题呈现；不添加新功能或网络健康探测。
- Visual regression: 真实Maestro整套场景通过并截图，人工查看发现四个二级页导航栏黑底，详情则正常；根因是Surface外层navigationBarsPadding把背景一并缩进。移除此额外padding，由页面Scaffold自身避让系统栏，待最终截图确认；原始失败截图保存在ui-final-smoke/2026-12-08_165719/，不以组件测试替代真实Activity视觉验收。
- Final device: 最终已安装APK，整套instrumentation → OK (52 tests)。搜索确认框连续关闭/重开时测试曾在新Dialog窗口注册前注入点击；独立真实Maestro操作正常，测试增加对关闭/重新出现的有界状态等待后整套GREEN，不跳过点击或确认断言。日志ui-final-device.log。
- Final local: test / assembleDebug / assembleDebugAndroidTest / lintDebug成功；Debug/Release各78项0失败，lint为既有6 Error / 84 Warning；新组件Modifier参数顺序警告已消除。
- Visual GREEN: 最终Maestro完整流程再次通过；Java ImageIO读取真实截图，四个二级页导航栏颜色均由#121212变为#f7f8f5，与页面边缘背景相同。截图8张已保存docs/acceptance/assets/ui-consistency-2026-12-08/。未新增运行时或开发依赖。
- Task1/2/3/4: complete — 78×2 JVM、52项真机、完整真实页面Maestro及截图复核通过；验收说明docs/acceptance/2026-12-08-ui-consistency.md，APK SHA256 7b13c70aec1c33a041ec0677be08533e5324e0f0bf5ffe24e15d4dfa03cbfa72。当前main未提交、未推送，保留所有已有数据与改动。
