# 折叠胶片 Logo 与冷启动过渡验收

2026-12-09；当前 `main` 工作区，未提交、未推送。保留此前播放和下载改动。

## 实现

- 桌面 adaptive、旧版 layer-list、单色主题图标及系统 splash 使用选定的 04 几何轮廓：珊瑚橙折叠胶片与播放切口，深色背景。
- 首页先组合并发起数据请求；装饰性 Canvas 覆层进行折页收拢、短暂停留、横向窗口揭示，Compose 标称时长 1350 ms。无新增依赖或网络素材。
- Application 持有一次性 gate；同进程重开首页、重建、已保存状态恢复均不重播。动画完成回调与实际 Compose 动画完成绑定。
- 系统关闭动画时直接完成覆层，保留系统静态启动图；没有额外定时等待。

## 证据

- `./gradlew test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --continue` 成功；Debug / Release 各 114 个 JVM 测试，零失败。
- 新增 gate / motion 单元测试 3 个；新增品牌资源 / Compose 设备测试 4 个，Pixel emulator-5554 Android 17 已通过。
- 全量设备第一轮 91 个 / 1 个失败：此前播放任务的 `lateNextCannotUndoTheMoreRecentPreviousIntent` 等待超时 15 s。隔离复跑 1/1 通过（1.135 s）；全量第二轮 91 个 / 2 个失败，同一用例及 `lateEpisodeResumeCannotReplaceTheNewEpisode` 超时。这些用例直接构造 PlayerViewModel，不执行首页品牌路径。全量设备回归未通过；未改动播放实现，也不继续扩大本次 Logo 工作范围排查。
- Maestro 新入口：`~/.agents/cache/maestro-flow/iCinema-c7c075f0/com.icinema/entries/brand/cold-launch.yaml`；复用真实搜索详情操作，显式 `clearState: false` 和空权限配置。语法与完整流程通过（31 s）：冷启动、搜索、详情返回、首页/片库/观看历史交互。搜索增加一条 WTO 搜索历史，不播放影片。
- 入口运行前后依赖指纹相同：`8cd5b7ca617b2b99a9ed5fc5ec6da8ba6f139e85751006f5a16070921642d3bb`。
- 独立只读审查未发现 Critical / Important 缺陷。
- `git diff --check` 通过。

## 视觉与时序

- [冷启动录屏](assets/folded-film-splash/cold-launch.mp4)、[Logo](assets/folded-film-splash/logo.png)、[窗口揭示](assets/folded-film-splash/reveal.png)、[首页首帧](assets/folded-film-splash/home.png)、[遮罩预览](assets/folded-film-splash/icon-masks.svg)。录屏仅保留 iCinema 启动片段。
- Android `am start -W` 报告 COLD，TotalTime 1735 ms、WaitTime 1792 ms。该数值是本次 Activity 启动观测，不能等同首页完全可见时间或交互耗时。
- 抽帧可见系统标志、Compose 折页及首页窗口揭示；已查帧未见白屏或双标。抽帧不能证明每一帧、各 OEM 和所有系统版本均无接缝。
- 首页数据 skeleton 在揭示时已经存在，网络内容可能随后才到达；动画没有等待这些内容。没有改动前同环境时序基线，不声称启动加速或零性能开销。

## 取舍与剩余边界

- 按仓库要求保留当前分支；按用户约束不提交、不推送，保留本次执行记录，不清理已有工作文件。
- 主色落在深底上的珊瑚标志，与获选稿的轮廓一致；不将整张构思卡片的珊瑚画布作为启动背景。
- Application gate 比单独判断 `savedInstanceState` 更严格，恢复消耗 gate；代价是进程恢复只显示系统静态 splash。
- 关闭动画直接进入首页，代价是没有额外品牌淡入停留。
- 使用已运行的 Pixel 模拟器，无新建/启动 AVD。realme 离线，不能确认其现有收藏、历史、下载或缓存。此前 Gradle 设备测试会自动卸载测试应用，因此后续使用 `adb install -r` 和直接 instrumentation 保留安装；无法证明早期模拟器原数据被保留。未执行清数据命令。
- 延后的小项：新增资源测试在 API 24–25 无条件断言 adaptive icon，需要 API 分支才能在旧版运行；当前设备为 API 37，不影响生产旧版 layer-list 资源选择。
- 延后的小项：Compose `performClick` 验证语义动作，不构成实际触摸穿透证明；Canvas 无手势修饰符，Maestro 验证结束后实际交互。单色与圆/方/水滴裁切提供几何预览，未验证 OEM launcher 实际遮罩。
- Android 7–11、12–16 真机接续、真实 TalkBack、低端机掉帧、真实系统零动画倍率启动及倍率在动画中途改变均未设备覆盖；关闭动画已由 Compose 注入关闭策略覆盖。
- Lint 有 6 Error / 87 Warning；6 个 Error 位于本次未改的 NotificationHelper / values/themes.xml。新增 splash 288dp 引起 VectorRaster 警告，为与 Android 无 icon background 的标准 288dp splash 尺寸对齐保留；已有 XML/WebP 图标重复警告仍在。

## 构建

当前验收 APK：`app/build/outputs/apk/debug/app-debug.apk`。

SHA256：`72471b0ff28607b0c8435b72de51d9517e797a525c1f1ca6fc8ba1d4661b9cf0`。
