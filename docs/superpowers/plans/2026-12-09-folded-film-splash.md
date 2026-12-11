# iCinema 折叠胶片 Logo 与启动动画实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 统一 iCinema 折叠胶片品牌标志，并让冷启动 Logo 动画顺滑揭示首页。

**Architecture:** 更新 adaptive launcher、系统 splash 和旧版窗口背景所用的矢量资源，再在 `HomeActivity` Compose 根上叠加只用于冷启动的品牌过渡。过渡不替换首页、不等待网络，只改变启动视觉层；统一的运动策略负责尊重系统减少动态效果。

**Tech Stack:** Kotlin、Jetpack Compose、Android VectorDrawable/adaptive icon、Android SplashScreen theme、现有 JUnit 与 Android instrumentation/Maestro。

**Spec:** `docs/superpowers/specs/2026-12-09-folded-film-splash-design.md`

## Execution Status

- [x] Task 1：品牌资源与设备资源回归；安全遮罩为几何预览，OEM 实机未覆盖。
- [x] Task 2：冷启动 gate、Compose 折页揭示、关闭动画策略；3 JVM / 4 新设备用例通过。
- [x] Task 3：完成 Maestro、构建、JVM、全量设备执行和证据交付；全量设备有此前播放测试超时，真实系统零动画倍率未验，详见验收报告。此勾选表示执行收尾，不表示所有回归通过。

详细证据、实施取舍和未覆盖项见 `docs/acceptance/2026-12-09-folded-film-splash.md`；当前变更保持未提交。

## Global Constraints

- `minSdk = 24`、`targetSdk = 36`；Android 12+ 使用系统 SplashScreen，API 24–30 保留兼容启动窗口。
- 不增加依赖、网络素材或启动预加载；首页首帧和交互不依赖动画完成后的网络请求。
- 品牌动画只在冷启动播放；热返回、Activity 重建及前后台切换不重复播放。
- 尊重系统关闭动画/减少动态效果设置，至少显示短淡入或静态标志。
- 保留首页状态及登录/偏好、本地媒体、收藏、历史、下载和缓存；不清除用户数据。
- 不在未获授权时提交或推送。

## Review Focus

- 系统 splash 与 Compose 覆层交接时不可见白帧、双标或长时间空屏；由启动仪器测试和真实冷启动检查覆盖。
- 进程恢复/热返回不能重播 Logo 或丢首页状态；由 gate 状态测试和重复打开/返回设备流程覆盖。
- 关闭系统动画时不得卡在动画中或等待过期 callback；由运动策略测试及关闭动画设备流程覆盖。
- Adaptive icon 在圆形、方形 mask 和 monochrome launcher 中不能裁掉折叠边缘或播放切口；由生成资源检查和多遮罩预览覆盖。
- 动画层不得拦截首页交互/无障碍焦点，也不得拖延首屏数据请求；由 Compose 语义测试和首页首帧时序验证覆盖。

---

### Task 1: 折叠胶片 Logo 资源

**Files:**
- Modify: `app/src/main/res/drawable/ic_launcher_foreground.xml`
- Modify: `app/src/main/res/drawable/ic_launcher_background.xml`
- Modify: `app/src/main/res/drawable/ic_launcher_monochrome.xml`
- Modify: `app/src/main/res/drawable/icinema_splash_logo.xml`
- Modify: `app/src/main/res/drawable/window_background.xml`（仅在新资源需改引用时）
- Test: `app/src/androidTest/java/com/icinema/ui/brand/FoldedFilmBrandAssetTest.kt`

**Interfaces:**
- Produces: adaptive foreground/background/monochrome 与系统及旧版 splash 使用同一“折叠 C + 播放切口”几何及珊瑚橙品牌背景。

- [ ] **Step 1: 写资源回归检查**

通过 target Context 的 Resources 实际 inflate `ic_launcher_foreground`、`ic_launcher_background`、`ic_launcher_monochrome` 和 `icinema_splash_logo`，渲染并断言珊瑚色出现在彩色标志、底色保持深色、monochrome 保持单色且均有有效 intrinsic bounds；另验证 launcher manifest 和 adaptive icon 仍引用这些资源。

- [ ] **Step 2: 运行检查确认旧 Logo RED**

运行：`./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.icinema.ui.brand.FoldedFilmBrandAssetTest`
预期：资源可 inflate 且颜色断言通过；旧版纯白 C+播放键因缺少珊瑚标志色而失败。

- [ ] **Step 3: 更新矢量资源**

将获选的 04 方向制作为适配安全区的珊瑚橙（设计参考 `#F86645`）前景标志，保留深色背景；monochrome 用单色实心形状表达相同轮廓。Android 12 splash 与 API 24–30 window layer 显示居中、等比例且留有安全边距的同一标志。

- [ ] **Step 4: 验证资源与构建**

运行：`./gradlew :app:assembleDebug`
预期：资源编译通过；检查圆、方、teardrop mask 及 monochrome launcher 实机/模拟预览中播放切口与 C 轮廓完整可辨。

### Task 2: 冷启动 Logo 变形过渡

**Files:**
- Create: `app/src/main/java/com/icinema/ui/brand/FoldedFilmLaunchOverlay.kt`
- Create: `app/src/main/java/com/icinema/ui/brand/BrandMotionPolicy.kt`
- Modify: `app/src/main/java/com/icinema/pages/home/HomeActivity.kt`
- Test: `app/src/test/java/com/icinema/ui/brand/BrandMotionPolicyTest.kt`
- Test: `app/src/androidTest/java/com/icinema/ui/brand/FoldedFilmLaunchOverlayTest.kt`

**Interfaces:**
- `internal fun shouldAnimateBrandLaunch(animatorsEnabled: Boolean, isColdLaunch: Boolean): Boolean`
- `@Composable internal fun FoldedFilmLaunchOverlay(visible: Boolean, onFinished: () -> Unit)`
- `HomeActivity` 将 `savedInstanceState == null` 作为新 launcher Activity 展示条件；只有首页 UI 已组合后才显示 overlay，热返回不重新触发。

- [ ] **Step 1: 写运动策略单元测试**

验证 cold+animators enabled 返回 true；热返回或 animators disabled 返回 false；策略值不依赖网络、登录或首页数据状态。

- [ ] **Step 2: 运行单元测试观察 RED**

运行：`./gradlew :app:testDebugUnitTest --tests '*BrandMotionPolicyTest'`
预期：策略函数未实现时编译/测试失败。

- [ ] **Step 3: 写 Compose 覆层测试**

在 Compose 测试中验证显示时存在品牌语义标记、结束 callback 最多调用一次、结束后 overlay 不再遮挡一个可交互的首页测试节点；将“减少动态效果”时动画关掉作为测试条件。

- [ ] **Step 4: 实现运动偏好与启动 gate**

在 API 26+ 读取 `ValueAnimator.areAnimatorsEnabled()`；API 24–25 使用系统 Animator duration scale 的兼容读取，异常时采取短、可结束的默认路径。用保存状态区分首次 launcher Activity 与热返回/恢复；动画终态和 reduced-motion 淡入都必须可靠触发 `onFinished`，不得由网络状态驱动。

- [ ] **Step 5: 实现 Compose 品牌过渡**

首页始终先创建在底层；overlay 以同一折叠胶片矢量呈现聚合、定形、短暂停留，再横向揭示首页内容并淡出。动画总时长目标约 1.2–1.5 秒；用户可立即与首页交互的时刻不得依赖影片数据加载。动画使用 Compose 原生有限状态/动画，不增加库。

- [ ] **Step 6: 接入 HomeActivity 并添加语义测试**

仅在冷启动且系统允许动态效果时播放完整过渡；reduced-motion 用短淡入/静态图；恢复或热返回直接显示首页。overlay 对 TalkBack 不重复暴露装饰性图形，且不抢首页的最终无障碍焦点。

- [ ] **Step 7: 运行 JVM 与 Compose 回归**

运行：`./gradlew :app:testDebugUnitTest --tests '*BrandMotionPolicyTest' :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.icinema.ui.brand.FoldedFilmLaunchOverlayTest`
预期：运动策略、首帧显示/收尾、callback 幂等、首页交互与减少动态效果均通过。

### Task 3: 集成验收与启动体验

**Files:**
- Modify: `docs/acceptance/2026-12-09-folded-film-splash.md`
- Create/modify: Maestro cached entry `<project-key>/com.icinema/entries/brand/cold-launch.yaml`（先确认实际缓存 project-key；不得另造第二份公共流程）
- Tests: 全部现存 unit/instrumentation 与新增启动 UI 测试

**Interfaces:**
- 复用 Task 1 的 launcher/splash 资源及 Task 2 的 Compose 冷启动 gate；不添加新的 production API。

- [ ] **Step 1: 建立冷启动 Maestro 验收入口**

验证启动时折叠胶片 Logo 可见、短时间后首页标题/主要内容可见、启动动画结束后首页按钮可操作；第二次从详情返回首页不重播启动动画。流程显式 `clearState: false`，不清除设备数据。

- [ ] **Step 2: 检查语法并在设备运行**

运行：`maestro check-syntax <absolute-flow.yaml`，再 `adb devices` 确认目标 device 后用 `maestro --device <id> test --no-reinstall-driver <absolute-flow.yaml>`。预期：真实冷启动与热返回断言全部通过，保存启动帧与首页截图。

- [ ] **Step 3: 验证完整构建和回归**

运行：`./gradlew test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --continue` 与 `git diff --check`。
预期：命令成功；逐项读取单元、设备和 lint 结果，不把 lint 命令成功表述为零问题。

- [ ] **Step 4: 记录启动体验与剩余边界**

记录 APK SHA256、Android 版本/设备、冷启动和热返回结果、减少动态效果表现、首页首帧/交互耗时对比及截图。确认收藏、历史、下载、偏好与缓存仍在；未覆盖的 Android 版本或无障碍路径明确标为未验证。未经明确授权不提交、推送或清理用户数据。
