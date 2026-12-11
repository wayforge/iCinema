# Offline Experience Implementation Plan

**Goal:** 在断网时展示最近的信息，并可靠访问可用的本地播放内容。

**Architecture:** 本地快照与在线刷新独立，使用同一个系统连接状态。媒体沿用现有 HLS 存储和代理。

**Tech Stack:** Kotlin, Compose, AndroidX AtomicFile, Room, Media3。

**Spec:** `docs/superpowers/specs/2026-12-10-offline-experience-design.md`

- [x] 快照：验证隔离、重建、空结果和详情选集；接入 CMS 详情、分类和搜索请求，保留旧首页快照。
- [x] UI：验证首页/搜索与详情有无快照的状态；加入系统连接状态，恢复时刷新当前内容；分类和下载页展示可用操作。
- [x] 播放：下载入口以任务 ID 读取原片源，HLS 离线读取磁盘；验证了下载任务不请求 CMS、磁盘未命中不取网，以及详情请求中途断网不会误切片源。
- [x] 验收：Debug 和 Release 单测各 127 项通过，Debug 和 AndroidTest APK 构建通过；Pixel 10 模拟器覆盖安装，85 项相关设备测试和断网冷启动冒烟通过。人工验收见 `docs/acceptance/2026-12-10-offline-experience.md`。
