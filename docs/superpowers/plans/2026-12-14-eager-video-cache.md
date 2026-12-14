# Eager Video Cache Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. 用户已授权按设计实施，当前会话直接执行，独立复核只读。

**Goal:** 当前视频持续整集缓存，等待显示真实加载进度，磁盘不足可回收并临时续播。

**Architecture:** ingest 负责有限并发接收，inspection 负责逐片识别和连续窗口，控制器订阅进展而不取消整集下载。文件与有界内存共用资源读取和指纹接口，主动离线下载仍严格要求持久写入。

**Tech Stack:** Kotlin、coroutines、OkHttp、Media3、Compose，现有依赖。

**Spec:** `docs/superpowers/specs/2026-12-14-eager-video-cache-design.md`

## Global Constraints

- 当前分支，不增加依赖、自动化测试、清数据、提交或推送。
- 当前清晰度整集包含广告持续接收，最多 4 个并发请求。
- 磁盘取消固定 512 MiB 上限；保留 256 MiB 空间余量，保护主动下载。
- 临时内存池最多 64 MiB，含进行中的资源；超大分片明确失败而非无限增长。
- 保留原时间轴、静帧、安全边界、版本隔离和目标帧确认。

## Review Focus

- 低空间／写盘中途失败：回收旧自动缓存，完整临时字节仍被识别和交付。
- 并发接收、切集及规则修改：旧任务不得污染新会话；乱序完成不扩大连续安全边界。
- 内存用尽：阻止远期无效接收，当前目标优先，不能 OOM 或循环重复下载。
- strict 下载与 Range 响应：临时播放不计为离线下载完成，读取期间不删除资源。
- 慢网持续播放：逐片放行，普通缓冲不反复重启解码器；速度和进度来源真实。

### Task 1: Shared readable resources and disk pressure

Files: `HlsPersistentCache.kt`、`PlaybackCacheManager.kt`、`HlsDeliveryProxy.kt`。

- [x] 资源提供 `openStream(offset: Long = 0): InputStream`，文本通过流读取，文件兼容性保留；内存数据也提供相同指纹和 Range 读取。
- [x] 自动磁盘缓存取消固定容量，低空间回收非 protected、非正在读取／写入的旧资源；增加会话资源保留与临时内存预算。
- [x] 新增播放专用接收方法，写盘失败可用完整有界内存；strict `writeFromStream` 保持严格持久语义。
- [ ] 定向复核完整性、并发空间与 clear generation，构建时验证接口。

### Task 2: Eager reception and incremental inspection

Files: `HlsIngestEngine.kt`、`HlsPlaybackInspection.kt`、`AdPlaybackController.kt`。

- [x] 会话接收全部变体分片（包含广告与依赖），最多 4 并发，有限重试与单请求回退，实际字节进度上报。
- [x] inspection Session 有独立生命周期与逐片状态；`inspect(session, positionMs, onProgress)` 只等目标准备条件，提供连续安全窗口与广告区间。
- [x] 控制器逐片更新边界，seek／mark 取消目标等待但不取消整集任务；detach 取消整集任务并释放临时资源。
- [ ] 定向复核暂停／前后台、快速 seek、片尾、规则修改、离线和失败边界。

### Task 3: Real video loading progress

Files: `AdPlaybackController.kt`、`PlayerSurfaceSection.kt`、必要 UI 接线。

- [x] 会话统计实际可用分片／总分片（含广告）、累计缓存时长、近窗网络速度、临时模式及阶段。
- [x] 统一首播／检查／缓冲加载框，已知总量显示按片段百分比，未知不定进度；等待目标画面文字明确。
- [x] 播放中后台下载不显示等待框；失败保留重试与静帧。

### Task 4: Verification and installation

- [x] 定向只读独立复核并处理证据充分的问题。
- [x] `git diff --check` 和 Java 17 的 `./gradlew assembleDebug` 通过；不运行测试。
- [x] `adb devices -l` 后在线设备 `adb install -r`；记录 APK 哈希，不清数据。
- [ ] 用户人工验收持续缓存、广告标记与加载框；存储故障未实测则明确标记。

## 执行记录

- 用户在设计确认中选择“按设计实施”；本会话直接执行，不再增加实施方式确认。
- Ruling: 按用户约束跳过技能默认的 worktree、TDD、提交和清理工作目录步骤；当前分支保护既有暂存／未暂存改动，以构建、只读复核、覆盖安装及人工验收代替自动化测试。代价是低存储与并发边界缺少自动化回归证据。
- 首轮实现整集最多 4 并发接收、独立 Session 生命周期、逐片边界和真实加载框，assembleDebug 通过（15 秒）。此后仍在处理复核与存储边界，首轮 APK 尚未安装。
- `HlsTemporaryCache` 对未知长度资源按实际增长预留额度，最多 64 MiB；临时模式进入有界近目标接收，磁盘正常时仍整集接收。超大单片不能绕过检查。
- 临时资源共用长度／指纹／流读取，代理 Range 改用统一读取；离线下载通过 isPersisted 保持严格写盘判定。
- Ruling: 临时模式对已接收并识别的广告保留判定、允许释放字节并继续找后续正片；规则变更后旧判定失效。这样连续广告超过内存容量时也不必同时保存整段广告。若规则改变需要重新判定已释放字节，必须重新接收。
- 独立只读代码复核已发起，尚未返回；实际吞吐、加载框真机显示、低存储故障均尚未验证。
- 独立复核返回 3 个重要问题，已逐项对照源码确认并修正：临时 Full 每秒重复请求改为等待 releaseVersion 变化；判定加入资源 SHA-256／长度绑定；严格下载使用 persistedText 防止内存清单冒充磁盘版本。复核前后均有构建通过，但最新收尾仍需最终构建。
- Ruling: 全部分片已接收后保留空闲会话 worker，不再发起额外网络请求，直到退出时取消；这样后续 seek 如遇磁盘回收缺片仍能补齐，代价是空闲时有轻量 250ms 调度检查。
- `docs/acceptance/2026-12-14-eager-video-cache-manual.md` 记录人工验收边界，低存储故障与同网吞吐比较暂未实测。
- 最终安装构建 assembleDebug 通过（5 秒），git diff --check 通过，在线设备 `RZGL415DRCK` 覆盖安装返回 Success。APK SHA-256：`b726c4638eb00ed415e65d45e5528523fd73e3d176bc0062d2ad1a05ac6f8cef`。未运行自动化测试、未清数据、未提交或推送。
- 用户反馈“缓存下载增速了”，但快进有缓存仍出现对话框，要求直接用视频 loading。去掉普通等待面板与线性进度条，延迟 250ms 显示转圈；目标帧等待仅转圈，实际下载可显示一行速度／缓存百分比。保留真实失败重试卡片。
- 快进延迟根因之一是统一 stop/prepare。改为播放器 READY、目标检查通过时优先直接 seek；1.2 秒无目标帧才重建 period。非 READY 仍按既有重建路径；静帧保留和确认条件不变，不承诺零延迟。该后续源码构建通过，实际快进耗时待验。
- 后续 loading／cached seek 版本构建通过（7 秒），覆盖安装返回 Success。APK SHA-256：`4fc4ca13b091e7b5e3f8a44b48e99ab3aa64fa63b64b4a882cbf04473051437c`。用户反馈下载增速已收到，新快进路径及无卡片外观尚待实际验收；未运行自动化测试、未清数据、未提交或推送。

## 后续反馈：快进检查阻塞与时间轴反馈

- 用户反馈快进仍差、快进／回退进度条等画面出来才更新。此轮不是继续调 loading 外观。
- 真机日志 `icinema-seek-still-slow.log` 新进程 9707：epoch3 请求至 inspection_ready 2649ms，seek 至 frame_confirmed 262ms；epoch4 前者 14605ms，后者 163ms；epoch5 前者 5338ms，后者 711ms。没有 cached_seek_reprepare，不能将本次长等待归因于重建或解码。
- 源码定位：snapshot 从目标扫描至整个现存缓存边界，没有达到 10 秒就绪条件后退出；对每个已知分片仍调用 contentFingerprint 等待 striped 资源锁，可能与远处下载冲突。oldTask.join 又会等待缺乏操作级取消检查的旧 snapshot。
- 调整：目标准备只检查到约 10 秒连续正片即可返回；后台边界计算最多看约 60 秒，但整集接收不受此限制。已有现代缓存通过 committedFingerprint 只读已提交元数据验证字节身份，不等待下载资源锁；确需计算旧指纹时使用可取消锁。逐片检查本次请求 coroutine 的取消，新增 prior_task_joined 日志分离旧任务等待。
- 进度条展示目标与历史分离：UI holding 期间以 targetMs 显示时钟／滑块，实际 checkpoint 与 heldPositionMs 不变。连续前进／回退累积 pendingTargetMs；广告目标重定位后 UI 随解析后的目标更新，不能将乐观目标写入观看历史。
- 调整后尚待构建、复核、安装与真机比较；资源锁的具体竞争者没有采样堆栈，条带冲突为源码支持的阻塞路径而非已直接测出的每次等待原因。
- 定向只读复核未发现广告门控／EOF／乐观历史回归，指出 inspect 返回前仍统计整集进度。已移除同步整集统计，复用已识别数量；Session 预计算依赖／资源集合，位置保护与广告区间扫描逐项响应本次操作取消。
- 复核修正后 assembleDebug 通过（4 秒）、git diff --check 通过，设备在线后覆盖安装返回 Success。APK SHA-256：`a7ca389d55a828ef08a3dd2cca59bd1109491136106cbe8c4cc9b6cc6d38c752`。不运行自动化测试、不清数据、不提交／推送。实际快进与目标进度展示待用户本次验证。
- 用户验收反馈“进度条更新相对及时，体验好很多了，但是画面呈现还是有些慢”。读取新进程 11695 日志 `icinema-seek-bounded-user-verified.log`：epoch3–17 的 request 至 inspection_ready 为 37–123ms；常规前进 cached_seek 至 frame_confirmed 为 133–466ms。epoch4 回退触发 1.2 秒无帧回退，seek 至出帧 2570ms；epoch6 回退 1082ms，epoch10 回退 105ms。连续回退 epoch11–17 的旧任务退出 0–8ms，最终 epoch17 从 decoder_reprepare 到 frame_confirmed 约 1453ms。
- 结论边界：本次确认进度交互与检查阶段显著改善，剩余画面等待集中在部分回退／连续跳转后的媒体加载和重建；具体等待请求／解码耗时尚未进一步拆分。不能宣称所有 seek 已瞬时恢复。用户本条询问调整原理，本轮只解释并记录，不继续盲目修改产品代码。

## 继续优化：回退缓冲与连续跳转

- 用户授权“继续”，范围为剩余回退／连续跳转画面等待；沿用当前分支、不写或运行自动化测试、不清数据、不提交／推送的约束。Using executing-plans；沿用本文件为执行记录，不新建 worktree 或测试工作流。
- 已核实实际本地 Media3 AAR 的 DefaultLoadControl 常量：back buffer = 0ms，retain from keyframe = false；PlayerViewModel 未配置 LoadControl。源码 HLS seekInsideBuffer 失败会取消加载并重置 sample queues。原日志 epoch4 回退后 buffered 降至目标，从磁盘重读多个缓存片段，1.2 秒时又重建并重新读取清单／片段。
- 连续回退 epoch12–17 均在 BUFFERING，控制器仅复用 READY，导致每次 stop／prepare；这是确定的额外重建路径，不是缓存缺失。
- [x] 配置平台 DefaultLoadControl 保留最近 30 秒媒体样本及其前置关键帧，不扩大前向缓冲与整集缓存；高码率／稀疏关键帧的内存成本尚未实测。
- [x] READY 或 BUFFERING 且无 playerError 时直接 seek，只有 IDLE／ENDED／错误状态或既有无帧兜底才重建。保持 pause、静帧、epoch、广告检查和目标帧确认。
- [x] 加入等待期间的 Media3 load／cancel／complete、playback state、decoder 初始化日志（不含 URL／请求头），区分本地读取、加载取消与解码；本轮先不盲改 1.2 秒兜底。
- [x] 定向只读复核、Java17 assembleDebug、git diff --check、在线设备覆盖安装。
- [x] 人工比较单次回退和连续点击，用户确认“两种操作都更快”；仅覆盖本次片源／设备。
- 定向只读复核无已证实重要缺陷，可进入设备验证。保留风险：30 秒是时间窗口而非固定字节上限，analytics 回调可能来自先前请求，须以 load id 关联；广告附近、EOF、暂停／后台／切集仍需人工覆盖。
- assembleDebug 通过（6 秒）、git diff --check 通过；既有 PlayerViewModel condition always true 警告未扩展修复。adb devices 在线后 install -r 返回 Success。APK SHA-256：`95b0c33fc3eeccb7713603e3754f3d29e3f1a7279b99abe480c2151367f224a6`。未运行自动化测试、未清数据、未提交／推送。
- 真机进程 14179，`icinema-seek-back-buffer-verified.log`：31 次 request 全走 cached_seek，未出现 decoder_reprepare／cached_seek_reprepare／failed；其中 7 次在下一次操作前确认画面，其余被后续目标取代。连续回退最终 epoch13 总耗时448ms（seek→frame365ms），更长连续回退最终 epoch33 总耗时708ms（seek→frame668ms）；同设备前版连续回退最终总耗时1577ms，不是严格相同操作／网络的基准测试。单次前进 epoch4 仍耗时950ms，不能宣称所有跳转瞬时完成。
- 当前进程代理日志有112次 serveResource CACHE hit，未见非 CACHE hit 的 serveResource 记录；这是此次播放从已有缓存交付的证据，不等于全部后台网络请求均已停止。
- 用户追问回退时“缓存进度变化”：源码确认浅色轨道取 player.bufferedPosition，且受当前 window.playableUntilMs 截断，不是整集磁盘缓存。回退重算目标窗口／播放器队列会改变此值；单纯回退不会主动清空磁盘。数值缓存百分比来自 progress() 全集可用片段统计，是另一口径。此条只解释现状，不擅自改成未经设计的全缓存轨道。

## 应用：独立本地缓存范围轨道

- 用户明确 apply 上条建议，直接实施。Using brainstorming／ui-ux-pro-max：在现有 Compose 时间轴内增加下轨，主轨保留播放缓冲和广告；设计已补入 spec，不重复要求批准。沿用禁止测试、提交、清数据与切分支的约束。
- Using writing-plans：本小改动补入现有计划，当前会话继续直接执行。文件／接口：`HlsPlaybackInspection.kt` 定义 `HlsCachedRange(startMs, endMs)` 及 `HlsVideoLoadProgress.cachedRanges`，现有 progress() 的一次扫描同时生成计数与范围；`PlayerSurfaceSection.kt` 的 PlayerTimeline 接收可选 cacheProgress（非本地受检会话为 null），传给 Canvas；`PlayerOverlayTokens.kt` 新增缓存轨语义色。检查重点为空洞、缺依赖、临时回收、投屏隔离、窄屏与广告斜纹。
- [x] progress() 同一次采样统计真实缓存范围，合并相邻片段，缺字节／依赖不显示；不取最远位置或检查窗口。
- [x] 已有 loading 状态传递到时间轴独立下轨，文字图例区分口径，临时模式明确，不污染 Player 的缓冲／历史／安全边界。
- [x] 定向复核、构建、差异检查、覆盖安装。
- [ ] 视觉、回退、空洞与临时回收按实际证据记录。
- 独立只读复核未发现已证实重要缺陷；9秒 assembleDebug 和 git diff --check 通过，adb devices 确认在线后覆盖安装返回 Success。APK SHA-256：`38c1267e073ad2f1c921c6db5d451948d5b86d2b27279c7d38c9da7320aa5263`。未运行自动化测试、未清数据、未提交／推送。图例窄屏／大字、TalkBack、碎片化范围性能和真实临时回收尚未实测，不宣称通过。

## 应用：单条叠加缓存

- 用户否定下方双轨，确认“灰色未缓存→浅色已缓存→橙色已播放，广告斜纹保留；不再单独展示内部缓冲”并 apply。Using writing-plans：小改动直接续用当前计划执行，沿用不测试／不提交／不清数据约束。
- [x] `PlayerSurfaceSection.kt` 删除下轨与图例；已有真实 cachedRanges 在原进度条同高绘制，再叠加已播放／广告／滑块；空列表保持空缓存，不回退使用播放器缓冲。普通／投屏无真实范围时保持原缓冲显示。保持临时缓存语义与无障碍操作。
- [x] `PlayerOverlayTokens.kt` 将 cachedTrack 改为浅色；未缓存底轨降低明度，不新增颜色／轨道。
- [x] Java17 assembleDebug、git diff --check、设备在线后覆盖安装，记录版本；不以编译通过代替视觉验收。
- 构建通过（5秒）、git diff --check 通过；adb devices 在线，install -r 返回 Success。APK SHA-256：`479444028dfe2cd6322e1ec223723975e5986ae7e0d079a8b6da682d7f19ee49`。仅 UI 与配色调整，无缓存／播放器策略变更。未运行自动化测试、未清数据、未提交或推送，单条视觉效果待人工验收。
- 定向只读复核无已证实重要缺陷；空列表不冒充缓冲、null 保留普通模式，广告／操作语义保持。颜色／横屏／TalkBack 需真机验收。
