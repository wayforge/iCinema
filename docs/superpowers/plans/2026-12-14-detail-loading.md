# 详情页加载状态 Implementation Plan

> **For agentic workers:** 使用 executing-plans 在当前会话执行，用户已 apply，不重复确认。

**Goal:** 获取最新详情期间保持加载，实际回退缓存时才显示缓存提示。
**Architecture:** 沿用 DetailViewModel 和 DetailReducer，延后缓存读取至网络失败，初始化与重试统一加载。
**Tech Stack:** Kotlin、Coroutines、Compose。
**Spec:** docs/superpowers/specs/2026-12-14-detail-loading-design.md

## Global Constraints

- 当前分支保留已有改动，不跑自动化测试、不新增依赖、不提交、不清数据。

## Review Focus

- 慢网不提前结束加载；失败有缓存/无缓存分别显示回退详情/错误。
- 离线直接回退缓存，重连重试恢复加载，取消或切换影片不发布旧结果。

### Task 1: 修改与验证

- [x] 修改 DetailViewModel 初始加载和 loadVideo(Long)，联网失败后才读取缓存。
- [x] 修改 DetailReducer 同片 LoadStarted，重试期间显示加载。
- [x] 只读复核，assembleDebug、git diff --check；有在线设备则覆盖安装。

## 执行记录

- 沿用用户手工验收与当前分支约束，替代技能默认 TDD、工作树和提交步骤。未验证的实际视觉行为在交付中明确说明。
- assembleDebug 通过（4 秒），git diff --check 通过。构建日志：/private/var/folders/xt/2xms00693_n2_0pz9nwwmnsr0000gn/T/opencode/icinema-detail-loading-build.log。
- 已覆盖安装到 Samsung SM-A175F（RZGL415DRCK），adb install -r 返回 Success。只读复核未发现 Important/Critical 行为问题；未运行自动化测试、未清数据、未提交。实际视觉效果待人工验收。

## 人工验收（待用户执行）

1. 在线进入已有缓存的影片详情：只经过加载态进入最新详情，不闪现“显示上次详情”。
2. 慢网等待：网络请求结束前持续显示加载态。
3. 断网进入：有缓存显示缓存和离线提示，无缓存显示既有离线空态。
4. 在线请求失败：有缓存显示“显示上次详情”，无缓存显示错误及重试；恢复网络或重试期间显示加载，成功后不再提示旧详情。
