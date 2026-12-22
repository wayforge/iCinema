# Batch Episode Download Implementation Plan

> **For agentic workers:** Use executing-plans inline；按用户已确认多选方案自主实施，不再增加确认轮次。

**Goal:** 详情页多选/全选未下载并批量入队，选集实时显示已下载图标。
**Architecture:** 复用单例EpisodeDownloadManager与Room下载表；管理器在同一commandMutex内判断并入队。详情订阅tasks并映射当前资源状态，UI选择与播放分离。
**Tech Stack:** Kotlin/Compose Material3、Coroutines、Room、JUnit、AndroidX Compose Test；不新增依赖。
**Spec:** docs/superpowers/specs/2026-12-22-batch-episode-download-design.md

## Global Constraints
- 当前分支，不提交/推送；保留既有未提交SDK/App改动。
- 不改SDK、数据库schema或既有单集显式重新校验语义；不新增保活服务。
- 当前线路；completed+progress100才标已下载；排队/运行/完成跳过，其他任务可恢复。
- 只用隔离缓存/数据库及受控短HLS做设备下载，不清用户下载数据；设备操作前adb devices，不启动模拟器。

## Review Focus
1. 并发单集/批量/重复点击不得重排完成项或产生重复任务。
2. 同影片不同线路/不同URL不能误标，待修复/删除即时清标。
3. 切换影片或线路不能提交旧面板选择，非HLS和空选不能入队。
4. 下载进度更新不能丢失已选集或改变播放/续看位置。
5. 长标题/窄屏/大字号、完整选集的状态标记与48dp控件仍可达。

### Task 1: 批量管理器与状态模型
Files: 新pages/download/BatchDownload.kt；EpisodeDownloadManager.kt；新test/pages/detail/EpisodeDownloadStateTest.kt；androidTest/pages/download/DownloadLifecycleTest.kt。
Interfaces: EpisodeDownloadRequest(videoId,videoName,episodeTitle,episodeIndex,sourceKey,sourceUrl)；BatchDownloadResult(added,skipped,failed)；suspend enqueueBatch(requests: List<EpisodeDownloadRequest>): BatchDownloadResult。
- [x] 写受控批量RED：completed/queued/running跳过；paused恢复；坏URL计失败；重复输入只一个任务；并发两批不重复下载。
- [x] 抽取锁内enqueue复用，batch持锁过滤并启动队列，取消继续抛出，失败按项统计。
- [x] 写状态映射RED：准确影片/线路/集号/URL，只有完成100标记；活动不可选，失败可选，错误记录不误标。实现纯函数映射并GREEN。

### Task 2: 详情状态、面板与图标
Files: DetailContract/Reducer/ViewModel.kt；DetailContent/DetailPlaybackSection.kt；新ui/BatchDownloadSheet.kt；widgets/EpisodePicker.kt；DetailUiTest.kt。
Interfaces: UiState.downloadTasks/isBatchSubmitting；DownloadEpisodes(videoId,sourceKey,episodes)；EpisodeItemUi.isDownloaded；BatchDownloadSheet当前上下文选择并回传所选集号。
- [x] Compose RED：批量入口/初始空选/全选跳过完成与活动项/提交明确目标；切换源清选择；不触发播放。
- [x] ViewModel订阅tasks，捕获并校验批量快照、防重入、IO入队并汇总反馈；UI多选面板复用Material3，最多70%高度，长列表lazy加载。
- [x] 预览/完整选集icon+stateDescription已下载，保留当前/续看描述；状态刷新不重置paging；动态清标及长标题大字号测试GREEN。

### Task 3: 验证与审阅
- [x] gradlew test :app:assembleDebug :app:lintDebug；runtime不变不重复运行其设备测试。
- [x] adb devices后跑DownloadLifecycleTest及DetailUiTest，观察受控两集完成与UI图标；必要既有播放相关回归。
- [x] 一次独立只读最终审阅，修复重要发现；按用户最新指示改装realme，由用户自行验收实际页面及播放；不下载整部真实剧。
- [x] 更新执行ledger、git diff --check、记录既有lint和未验证项。

## 执行记录
- 设计确认：用户选择「按多选方案实现」。原地执行，计划即任务清单。
- Pre-flight: Task 1产出批量请求/结果及任务状态，Task 2消费相同接口；Task 3沿用受控Room/HTTP fixtures，无新增依赖或schema变动。
- 采用当前文档作为持久任务ledger，原地执行与不提交约束优先于技能的worktree/commit脚本；最终一次独立只读审阅。
- RED: `:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --continue` 因新增状态/批量/UI接口尚未实现而失败；日志 `batch-download-red.log`。
- GREEN初轮: 同命令退出0。真机35例31通过，新批量并发/过滤和多选/完成图标均通过；4个既有详情用例失败，证据是已改为数字分段/pager但测试仍定位旧文字/跨页首行，以及焦点Text本身已合并语义而测试定位其后代。保留原断言目标，更新定位及分页边界预期后复验。
- 补充验收：旧暂停记录恢复顺序、ViewModel过期影片/线路/资源拒绝及完成→待修复→删除订阅、进度更新保留选择/切源清空、短原生窗口双倍字号。
- RED确认：旧暂停任务顺序实测 a→c→b，期望 a→b→c；改用入队时间并给同毫秒分配递增值，恢复任务追加到现有队列。
- RED确认：插入Room后取消提交导致已接收记录停在queued超时；将单项持久化与启动交接作为短不可取消区间，每集前继续检查取消，避免离开详情遗留无人启动的任务。
- 一次边界测试因漏import/测试返回非Unit修正测试后重跑；屏幕进入Dozing造成NoActivityResumed，经dumpsys确认后唤醒，不作为产品失败或跳过用例。
- 扩展设备41例：40通过，队列顺序、取消交接、部分存储失败和VM订阅完整通过；唯一失败是短窗口测试对固定关闭按钮调用performScrollTo（无滚动父级）。长标题选择、提交按钮和非HLS禁选断言已通过，关闭按钮改为直接assertIsDisplayed，完整三类回归进行中。
- Task 1 complete: JVM状态模型GREEN；DownloadLifecycleTest全部通过（上述41例运行内），包括8次并发批量只创建2项且每资源请求一次。
- 独立只读审阅：ses_d62d26d80ffe6sqRj30aVCXNsE，仅本次feature路径及相邻调用方，不审阅/修改既有SDK工作。
- 审阅Important 1已核实：DetailActivity的onDispose发送ClearVideo，Room订阅存续但Reducer清空tasks；新增recreation单测实测失败（预期一条completed，实际空列表）。保留下载快照与真实提交状态，并补同VM clear/reload且数据库无变化的设备断言。
- 审阅Important 2核查：将LocalConfiguration设为320dp屏高/双倍字号；原assertIsDisplayed只证明部分可见，补至少48dp实际裁剪可见区域的断言，避免零高度/极小可点击区被误认为通过。
- 完整设备68例中65通过；全部下载与详情通过。3个既有PlaybackDownloadIsolationTest失败（clearingThePlayerDoesNotPauseAnExplicitDownloadAlreadyInProgress/aMissingDownloadedSegmentIsNeverFetchedByThePlayer超时；cachedPlaybackAppliesFingerprintRulesLearnedFromAnotherPlaylist预期2项实际3项），独立复现和根因核查中，不隐去失败。
- 完整`gradlew test :app:assembleDebug :app:lintDebug`退出0；lint维持项目非阻断策略，具体既有诊断以最终报告为准。
- 审阅Important 2 RED确认：从弹窗外获取屏高（与既有EpisodePickerModal一致）后，320dp/2倍字号下列表实际可见131px，小于48dp=144px；原测试中的LocalConfiguration被Dialog自己的Android配置覆盖。已将标题/全选操作一并放入LazyColumn，仅提交按钮固定，面板仍70%屏高；关闭按钮可滚回顶部访问。最终GREEN待本轮设备验证。
- Review fix pass: 仅上述两项Important，无Critical/Minor或Declined-to-judge。配置重建修复由JVM RED及同VM clear/reload设备断言覆盖，短屏修复由裁剪后48dp可见区域断言覆盖。
- 对照验证使用受控临时源码副本：保留本轮前SDK/App迁移，恢复feature涉及的既有文件为HEAD，使用原版PlaybackDownloadIsolationTest，工作区原文件不回退；该副本仅验证3个既有失败，不交付或保留安装版本。
- 对照结果：3/3相同失败（两项10000ms超时、fingerprint清单2→3），日志`batch-download-baseline-device.log`。确认不是本次引入；本轮不扩大为播放器/识别器修复，作为已知基线边界交付。
- 最终本地验证：`gradlew test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`退出0；App Debug/Release各176/176，source-api 2/2，runtime Debug/Release各25/25，总404例无失败。App lint既有`PlayerContent.kt:44 UnusedBoxWithConstraintsScope`，1 error/91 warnings/1 hint，与改前一致，Gradle按项目配置不阻断。
- 审阅两个Important已修复；无延期Minor，无未决审阅意见。`git diff --check`通过，当前工作区未提交/未推送。
- 最终设备验证：44/44通过（DownloadLifecycleTest、DetailUiTest全类及4个详情/播放隔离用例）；包括两项审阅修复、批量完成/去重/顺序/取消与重建快照、完整选集分页焦点、单集显式下载、普通播放不建任务、离线播放不加载CMS。日志`batch-download-reviewed-device-final.log`。
- 最终APK SHA256 `4ccd8359a4945e8ef258c4fbe327f22845292132eac032bd42e40098c00a0ff7`，已由connected测试保留数据安装至RZGL415DRCK。
- Task 2 complete: JVM 176/176及上述设备44/44 GREEN；Task 3剩实际页面/播放Maestro与最终记录。
- 用户最终指示：安装到realme，用户自行验收。ADB确认唯一在线bac2b38a，RMX3161，manufacturer=realme；对最终APK执行`adb -s bac2b38a install -r`，不继续自动点击或真实下载。
- Maestro实际页面验证未执行到业务步骤：两条入口均在deviceInfo连接阶段失败（目标原RZGL415DRCK）；之后设备切换为realme。新增批量选择YAML仅语法检查通过，不登记成功；既有播放入口本次未验证，不沿用历史成功作为本轮结果。
- 最终验收范围调整为用户手动验收；自动验证证据为本地404例、设备44例、构建和上述基线对照。realme覆盖安装命令返回`Success`，不自动启动应用或操作页面。Task 3 complete。
