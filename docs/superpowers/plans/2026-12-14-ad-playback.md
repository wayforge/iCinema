# 广告识别与播放衔接 Implementation Plan

> **For agentic workers:** Use executing-plans inline. 用户已授权 apply；不再重复请求确认。以本文件复选项记录执行进度。

**Goal:** 提前识别、正片静帧等待、稳定原始时间轴与广告区间标记。

**Architecture:** 统一识别服务负责规则与缓存；HLS 检查器负责资源准备；会话控制器负责播放器门控；UI 只展示。复用既有下载、缓存、代理及规则格式。

**Tech Stack:** Kotlin、Coroutines、Hilt、Media3 1.2.0、Compose。

**Spec:** `docs/superpowers/specs/2026-12-14-ad-playback-design.md`

## Global Constraints

- 只改当前分支，不提交/推送，不新增依赖、不清数据。
- 用户指定人工验收，不新增/运行自动化测试；以 assembleDebug、diff 检查、只读代码复核验证。
- 无在线设备时不启动模拟器。

## Review Focus

- 首帧与广告边界：未知区间不得未经检查进入呈现，目标帧回调不可误用旧会话。
- 连续拖动/切集：仅最新目标有效，历史不提前记入目标。
- 暂停/后台/投屏：检查完成不得擅自播放或恢复旧音量。
- 离线/慢网/失效地址：有界等待与显式错误，不永久停顿或绕过检查。
- 规则更新/轨道：缓存失效，广告色在已播放区仍可见，缓存不得跨空洞。

### Task 1: 识别与资源准备

- [x] 新增 `core/ad/AdRecognitionService.kt`，版本化缓存及统一匹配。
- [x] 规则版本、预编译正则；播放 ingest 与下载使用同一识别入口。
- [x] 新增 `core/hls/HlsPlaybackInspection.kt`，顺序接收、依赖检查、有限窗口及区间快照。
- [x] 本地会话保留原时间轴，固定可门控的变体；原始广告资源不因匹配而从队列移除。

### Task 2: 播放门控

- [x] 新增 `core/AdPlaybackController.kt`，接入准备、边界、seek、规则刷新、暂停和生命周期。
- [x] 状态包含等待目标、已检查数量、恢复范围和广告区间。
- [x] 保留实际历史位置；过期会话和请求失效；失败不自动放行。

### Task 3: UI

- [x] 接线检查状态，保留有效 TextureView 静帧至目标帧就绪；首播使用影片封面。
- [x] 独立准备进度与文案；主时钟冻结。
- [x] 紫色斜纹广告轨道、短区间刻度、拖动文字与无障碍语义。

### Task 4: 验证与交付

- [x] assembleDebug、git diff --check；只读独立复核，修复实质问题。
- [x] adb devices；有在线设备则覆盖安装，无设备记录未安装。
- [x] 记录构建、APK、未验证边界及人工验收清单。

## 执行记录

- 起始工作区干净。沿用仓库当前分支；用户此前指定不运行测试，优先于技能默认 TDD/提交/工作树步骤。
- 本轮识别覆盖为精确指纹与既有规则；相似识别不纳入本轮，不以“未命中”宣称正片绝无广告。
- Ruling: 保留独立分片 VOD 检查门控，直播/外置音轨等保留旧路径 — 不能假定不同轨道共用已检查的时间轴 — 代价是这些格式没有本轮同等保护。
- Ruling: 精确指纹匹配优先返回，不继续扫描正则；规则热路径不自动补充旧 URL 规则的全局指纹 — 避免一次识别中改变规则版本和扫描全部候选 — 旧规则仍按原范围匹配，预览及人工标记仍可补充指纹。
- 首轮 Kotlin 编译、assembleDebug、diff --check 通过。设计 builder check 的供流接管、实际观看位置及帧显示确认建议已接入。
- 独立代码复核三项 Important 已修正：有效同位置目标复用确认帧，无确认帧时重新 prepare；滚动检查失败以当前实际位置作为重试目标；下载缓存缺失进入既有修复卡并保留待恢复位置。定向只读复核确认三项内无残留问题。
- lintDebug 执行完成，报告有既有问题：1 Error、85 Warning、1 Hint；唯一 Error 是未修改的 PlayerContent.kt:44 / UnusedBoxWithConstraintsScope，未扩大范围处理。
- 最终 assembleDebug 通过（12 秒），git diff --check 通过。APK 已通过 adb install -r 覆盖安装到 Samsung SM-A175F（RZGL415DRCK），返回 Success。未运行自动化测试、未清除数据、未提交或推送。
- APK 哈希、验证日志和实际播放的未验项目见 docs/acceptance/2026-12-14-ad-playback-manual.md；真实片源的边界暂停、静帧衔接及上游兼容性待用户人工验收。

## 人工验收反馈：标记广告后准备超时

- 用户真机反馈：点击标记广告后显示“片段准备超时，请重试或切换线路”。尚未确认是检查窗口超时还是目标帧确认超时，不视为已修复。
- 已沿标记 → 规则更新 → recheck → inspection → paused seek → frameReady 追踪；既有日志未记录末端换帧阶段。
- 新增 iCinemaAdPlayback 阶段日志，仅含请求代次、播放位置、检查边界、帧位置和 TextureView 时间戳，不记录片源 URL。
- 诊断构建 assembleDebug 通过（4 秒）、git diff --check 通过。设备为 Samsung SM-A175F，观察时处于 Dozing；实际复现待设备解锁。
- 用户已在诊断版复现。epoch=5 检查用时约 114ms，目标从 27120ms 调整到 30280ms，已检查至 40360ms；15 秒后播放器仍为 BUFFERING、buffered=30280ms，未收到目标帧。前两次标记均收到并确认新帧，排除本次是纹理时间戳不变或帧位置被拒绝。代理在旧预读后约 30 秒才再次返回缓存分片，与等待未检查资源阻塞旧 Loader 的路径一致。
- 同时日志证实 installed 旧任务取消时会把 IO 的 Canceled 写入新 epoch 状态；增加 installedEpoch 守卫，过期任务不能发布错误。
- 修正：确需换帧的受控跳转统一 stop → seekTo → prepare，释放旧 MediaPeriod/Loader 后从已检查目标重新准备；保留同位置且有已确认帧的复用路径。代价是广告跳转需要重新准备解码器，静帧继续保留至目标帧确认。
- 区分片段检查与目标画面两种超时，避免统一提示掩盖故障阶段。修正后的实际点击恢复待真机验证。
- 只读复核支持重建加载链的修正：更准确的阻塞假设是 seek 重置队列后等待旧 Loader，而非成功命中队列的 in-buffer seek；30 秒为 PlaybackMediaSourceFactory 显式 readTimeout。旧 socket 仍可能暂存，修正解除新播放链对旧 Loader 的依赖；具体阻塞请求仍缺开始日志，原因保持为高度吻合的推断。
- 增加代理 waitInspection 的开始/结束日志（分片序号、代次、等待时长、缓存命中），供后续核实具体阻塞请求，不记录 URL。
- [x] 复现并区分检查/首帧阶段；完成针对性修正与只读复核。
- [x] 最终构建覆盖安装后，请用户再次执行同一操作，读取 frame_confirmed 与等待时长确认实际恢复。
- 最终构建曾因服务重启被取消；恢复后 assembleDebug 通过（2 秒）、git diff --check 通过，adb install -r 返回 Success。APK SHA-256：be8a59f6494dfcb86dbbed3576b39d3a0bd372ae35339e0107954ba198b4be56。
- 用户在修正版选择“已恢复播放”。新进程 21694 的 epoch=3/4/5 三次标记后跳转均收到 frame_confirmed；从检查完成到目标帧确认分别约 1065ms、866ms、891ms。随后 epoch=6 的边界衔接也在约 853ms 内确认画面。新进程未出现准备超时或旧任务 Canceled 污染。
- 验证范围为该设备、该片源的本次操作；慢网、其他片源、快速连续拖动及后台切换未追加实测。未运行自动化测试、未清数据、未提交或推送。
