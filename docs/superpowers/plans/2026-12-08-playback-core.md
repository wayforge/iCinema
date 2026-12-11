# 播放核心优化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 限制播放预取/缓存开销，修复下载和清理竞态，交付可人工验收APK。
**Architecture:** 复用HLS L1/L2与Room；共享缓存URL锁、原子提交和epoch；播放按需滑动窗口；下载任务串行且取消隔离。
**Tech Stack:** Kotlin、OkHttp、coroutines、JUnit、Android instrumentation，无新增依赖。
**Spec:** ../specs/2026-12-08-playback-core-design.md

## Global Constraints

当前main/f1331ef；全程授权设计/实施/测试/覆盖安装；不提交、不推送、不清真机用户数据、不启动模拟器、不改schema；旧缓存保守保护；新自动缓存预算512MiB，主动下载不受此预算淘汰。

## Review Focus

- 正在写入时清空，旧写入不得重新出现。
- 暂停A并恢复B，A不得继续；删除最后分片下载中的任务不得复活。
- 多个读取方请求同资源，完整请求只获取一次；Range不污染完整缓存。
- 切集旧结果不得影响新集的准备状态、指纹或广告冻结。
- 长VOD只有限预取，live重载不永久返回过期清单，未知树不能借用其他影片snapshot。

### Task 1: 缓存完整性与存储边界
Files: PlaybackCacheManager.kt、hls/HlsPersistentCache.kt；test/.../HlsPersistentCacheTest.kt。
Interfaces: protect(urls:Collection<String>):Unit；withResourceLock(url:String,block:()->T):T；保留既有write/cachedResource/contentFingerprint/clearAll。
- [x] 写预算/保护旧数据/原子失败/epoch清理/bulk输出测试并观察RED。
- [x] 实现512MiB自动缓存LRU、保护、流式指纹、原子replace、清理epoch和低磁盘失败行为。
- [x] 运行直接相关JVM测试GREEN；主会话核对调用契约（Debug/Release各106项全部通过）。

### Task 2: 下载状态与取消
Files: EpisodeDownloadManager.kt、DownloadViewModel.kt及必要DAO条件更新；androidTest/.../DownloadLifecycleTest.kt。
Consumes: Task1 protect、withResourceLock。
- [x] 写并发enqueue/遗留running/暂停恢复不同任务/清理阻塞下载/缺失缓存重下载测试，观察RED。
- [x] 修复任务隔离与Call取消，清理等待worker停止；IO统计、保护资源和共享锁，恢复仅暂停不自动网络。
- [x] 相关隔离设备测试GREEN（最终下载13项全部通过）。

### Task 3: 有界播放与请求协作
Files: HlsIngestEngine.kt、HlsDeliveryProxy.kt、HlsPlaybackGateway.kt；androidTest/.../HlsPipelineTest.kt。
Consumes: Task1 withResourceLock。
- [x] 长清单预取/取消Call/live更新/未知snapshot写测试并观察RED。
- [x] 实现最多6项前向预取、代理需求推进、Call取消与generation核对，相关树查找，live缓存刷新。
- [x] 共享URL锁接入代理及ingest，缓存落盘失败仍可输出网络数据；相关12项测试GREEN。

### Task 4: 播放器请求代际与进度身份
Files: PlayerViewModel.kt、必要独立playback checkpoint/helper；androidTest/.../PlayerSwitchingTest.kt。不修改HLS/cache/download/session或已有PlaybackDownloadIsolationTest。
- [x] 编写独立真实VM+gateway+隔离Room用例：迟到Load/SelectEpisode/SelectSource/next/previous、切换前保存旧集、切换中ON_STOP、投屏远端时钟、ViewModelStore释放、完成状态顺序写入（9项，已观察全部RED）。
- [x] 测试先交主会话运行并观察RED，等待结果后实施；本agent不运行Gradle/adb、不提交。
- [x] 统一请求代际和原子state更新；checkpoint绑定实际播放身份及正确本地/远端时钟，切换前/ON_STOP/onCleared保存按序且不覆盖complete。
- [x] 主会话运行GREEN及已有投屏owner/主动下载隔离回归（最终播放器10项及完整87项设备测试通过）。

### Task 5: 独立复核与交付
- [x] 独立只读审查，修复重要问题；静态复核全部关闭，新增GREEN回归全部通过。
- [x] test、assembleDebug、assembleDebugAndroidTest、lintDebug、git diff --check，读取报告。
- [x] adb devices后覆盖安装，完整设备回归、真实播放冒烟，保护用户数据。
- [x] 验收文档记录受控前后指标、APK hash、人工步骤及未验证边界。

## Ledger

- 自主设计与执行已授权，不重新请求方案批准。缓存与下载实现可委派给互斥文件的agent；主会话统一Gradle/设备测试，避免并行写构建/抢占真机。
- 初始静态证据：HlsIngestEngine:581-595全量入队，cancelSession仅改代数；HlsPersistentCache:217-223先删再提交，clearAll无epoch；PlaybackCacheManager:18无限；EpisodeDownloadManager:200全局stopMode清零。
- Task3 RED: HlsPipelineTest 6/6按预期失败，core-pipeline-red.log。实证包含cancel缺失、live冻结、同资源重复请求、未知snapshot串集、100分片清单整集预取/seek全量。
- Task1 RED: HlsPersistentCacheTest 21项12失败，core-cache-download-red-build.log；涉及LRU、保护、atomic替换、短读、低disk、锁/读取保护及stream降级。其余既有行为通过，未伪称21项全RED。
- Task2 RED: DownloadLifecycleTest 7/7失败，core-download-red.log；并发24次enqueue返回22个不同ID；恢复/修复缺片超时；pause/delete/clear均没有取消Call。
- Player RED: PlayerSwitchingTest 9/9失败，core-player-red.log；迟到视频/源/集覆盖新选择，投屏90s写成local30s，切换/退出没有最终记录，旧checkpoint覆盖完成状态。AAC fixture已实际READY，排除假失败。
- Ruling: Task1缓存generation只负责拒绝已开始writer；Task3还捕获缓存generation，使clear之后旧预取队列不能作为新writer回填。按需播放HTTP请求可以重新产生缓存，这是用户继续播放的新需求。
- Task 4: PlayerSwitchingTest.kt已写9项受控设备用例；独立隔离目录、真实Room和HLS静音AAC、BizPort闩锁；仅静态检查与AAC帧完整性校验通过，未运行Gradle/adb，未改production；等待主会话RED结果后实施。
- 集成1：Debug/Release各105项中唯一失败为isCached等待被测试持有的URL锁；修为状态查询不拿网络锁、不改LRU/mtime，新增recency回归后各106项全部通过。
- 集成2：HlsPipelineTest+DownloadLifecycleTest共18项，16通过；2项新206完整性测试按预期RED。代理透传206但不缓存，ingest与主动下载只允许完整200响应，已补修待设备GREEN。
- 受控输出：idleMediaRequests=6 / playlistSegments=100；seekMediaRequests=5（命中重叠窗口，异步观察点，不作为最终seek总量）。
- 最终构建1：test、assembleDebug、assembleDebugAndroidTest、lintDebug全部命令成功；Debug/Release各106项零失败。lint仍有6项既有Error及86项Warning（新增2个UsableSpace建议，默认保留256MiB真实空闲余量）。完整设备回归运行中。
- 完整设备回归1：OK (79 tests)，原有52+pipeline8+download10+player9全部通过。真实搜索/详情/首页/片库Maestro通过；第二次播放流程在搜索提交时前台变为其他应用，未作为播放器失败依据，需重新验收。
- 独立review四项Important均实跑RED：旧prepare等URL锁后抢回会话；generation0清单/队列跨clear回填；下载等URL锁时pause/delete/clear不结束；广告预览206污染完整缓存。新增设备35项8失败，其余27仍通过。
- review另发现checkpoint已保存60s、90s在途时最后回拖60s被去重丢弃（JVM1项RED），及同session完成后重播不能存进度（设备RED）；已交实现者修复。
- cache review补测32项3失败：等待锁取消、获锁后取消解锁、条带碰撞预算。expectedGeneration stale writer测试通过；实现改为50ms可取消锁等待与实际活跃key保护，待GREEN。
- main修复：awaitReady阻塞读取后检查协程取消与会话令牌，startSession原子检查expectedGeneration；预取及队列捕获缓存epoch，writeText/writeFromStream在缓存stateLock内校验expectedGeneration；预览共享URL锁/二次查缓存/严格200及expectedLength。
- 最终构建2：全部指定Gradle任务成功；Debug/Release各111项零失败（新增cache4+checkpoint1），lint仍6Error/86Warning。独立review复核原4Important+1Minor及checkpoint两问题全部关闭。APK SHA256 c39ab8fdf1fce4ffa448737fa5c3d3de3f7d57cc4a486eeeac2d6300d0b2c779，最终87项完整设备回归中。
- 最终交付构建3：旧prepare锁等待被替代使用CancellationException，避免正常取消被误当作未处理IOException（构建2设备86/87通过，唯一为此异常类型）。修正后Debug/Release各111通过；完整设备OK (87 tests)，lint6Error/86Warning。APK最终SHA256 b94d775cbc57751a8b1cabe5ad4d03f67e6f4ac1d62ae97b6e12b7f828e5f449，已覆盖安装，勿再引用旧哈希。
- 最终受控指标：idleMediaRequests=6，seekMediaRequests=10，playlistSegments=100；每媒体响应1024字节。真实Maestro初次播放流程只证明进入播放器，截图仍缓冲，已将正在缓冲加入notVisible等待以复核实际出画。
- 最终真实播放通过：最终APK Maestro完整搜索/详情/继续播放/等待缓冲结束/正常返回；截图确认真实视频画面、暂停按钮、02:03/42:56。两张截图归档docs/acceptance/assets/playback-core。DLNA真实接收器仍未验证；未提交或推送，未清用户数据。
