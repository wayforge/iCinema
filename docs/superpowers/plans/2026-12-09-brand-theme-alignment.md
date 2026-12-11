# iCinema 系统主题与直接启动 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 折叠胶片 Logo 与首页共享系统深浅外观，静态系统启动后直接进入首页。

**Architecture:** 保留首页 `isSystemInDarkTheme()`；通过 values / values-night 资源提供平台启动窗口与桌面图标颜色。删除 Compose 启动覆层及其专用 gate、策略和过时测试。

**Tech Stack:** Kotlin、Compose、Android VectorDrawable、JUnit / Android instrumentation。

**Spec:** `docs/superpowers/specs/2026-12-09-brand-theme-alignment-design.md`

## Global Constraints

- 在当前分支实施，保护已有播放、下载等未提交改动；不提交或推送。
- 不新增依赖、定位权限或主题定时器，不修改用户数据。
- minSdk 24；系统按日照切换需要用户在设备系统设置中启用。
- 静态图形保持已选折叠胶片几何；monochrome 不变。

## Review Focus

- 浅色、深色资源解析与首页实际主色、背景一致。
- API 24–30 兼容窗口与 API 31+ 系统 splash 均读取日夜颜色。
- 首帧无自定义覆层，不需要推进 Compose 动画时钟。
- Activity 重建与重新打开保持直接进入。
- OEM launcher 可能缓存桌面图标；资源适配不等于能强制刷新缓存。

### Task 1: 日夜品牌资源与直接启动

**Files:** `HomeActivity.kt`、`ICinemaApp.kt`；`ui/brand/` 过时启动实现及其专用测试；`res/values/colors.xml`、新增 `values-night/colors.xml`、`values/bools.xml` 与 `values-night/bools.xml`；`res/values*/themes.xml`；三份彩色品牌 drawable；`androidTest/.../ui/brand/FoldedFilmBrandAssetTest.kt` 与新增 `HomeDirectLaunchTest.kt`。

**Interfaces:** 保持 `iCinemaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content)` 不变。平台 drawables 读取 `brand_primary`、`brand_fold`、`app_window_background`；首页不再消费品牌 gate。

- [x] **Step 1:** 更新实际 drawable 渲染测试，在浅/深 ConfigurationContext 下验证主色、折页色、背景与设计配色一致；断言 monochrome、启动主题与 manifest 无定位权限。
- [x] **Step 2:** 新增真实 HomeActivity 首帧测试，冻结 Compose 时钟时无 `folded-film-launch-overlay` 且首页可见，重建后同样成立。
- [ ] **Step 3:** 旧实现的失败断言未取得。首次运行缺少 Java 17 工具链，第二次运行遇到 Compose 测试导入编译错误。
- [x] **Step 4:** 资源浅色为主色 #006B57、折页 #0D4F3E、背景 #F7F8F5；深色为 #82D5C3、#359582、#101715；启动系统栏图标按主题切换。移除 HomeActivity 覆层和 Application gate，并删除仅用于旧动画的实现与测试。
- [x] **Step 5:** 三星设备通过 5 项品牌和启动测试。`./gradlew test :app:assembleDebug :app:lintDebug --continue` 执行成功，debug 与 release 各 111 项 JVM 测试通过。lint 报告 6 项错误、86 项警告，包括已有的通知权限、旧 API 兼容性检查。`git diff --check` 通过。
- [x] **Step 6:** 使用 `adb install -r` 安装到三星 SM-A175F（Android 16），看到浅色和深色首页，并恢复原浅色模式。APK SHA-256 为 `fc482e772ffd7c0b7ddc24e31d0885a9f7d8bbdf7929b6a35313f34b9f280299`。未等待真实日落切换，也未在 Android 24–30 或三星桌面实测图标缓存刷新。
- [x] **Step 7:** 独立只读审查未发现本次改动引入的重大回归。现有通知渠道初始化调用 API 26，仍影响 API 24–25 的启动兼容性。资源测试未验证 OEM 桌面图标刷新或系统启动画面的实际交接帧。

**设备数据异常：** 设备日志显示 Gradle `connectedDebugAndroidTest` 运行期间触发了 `com.icinema` 的数据清理，测试结束时卸载了目标应用。后续 `adb install -r` 是重新安装，系统日志没有显示从备份恢复。设备原有本地数据未得到保护，恢复情况未确认。
