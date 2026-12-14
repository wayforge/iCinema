# Player Cast Dialog Implementation Plan

> Use executing-plans inline. 用户要求直接实施、免测试人工验收；不增加审批/提交/测试步骤。

**Goal:** 恢复当前 TS 广告快捷按钮，将播放器投屏改成轻量影院风居中 Dialog。

**Architecture:** UI-only 接线修复；独立 PlayerCastDialog 复用 CastState 和原业务回调。保持详情页、选集侧栏与业务引擎不变。

**Tech Stack:** Kotlin、现有 Compose/Material3。

**Spec:** `docs/superpowers/specs/2026-12-11-player-cast-dialog-design.md`

## Global Constraints

当前分支；不新增依赖、不提交、不推送、不清数据、不跑自动化测试。只 assembleDebug、diff 检查、检测设备后 realme 覆盖安装。

## Review Focus

- 广告标记必须走原身份/时间快照，不用当前 UI index 拼接 TS。
- HLS 未加载/准备中/错误时不可启用误操作；规则管理仍可达。
- 投屏只显示真实设备和状态；重扫后已连接设备仍可断开；连接中禁止重复选择。
- 短屏、大字、长设备名：内容可滚动、关闭和刷新保持可达。
- 关闭 Dialog 不等于断开，详情页/选集/业务时序不改变。

## Task 1: Restore quick action and cast presentation

**Files:** 修改 `app/src/main/java/com/icinema/pages/player/ui/PlayerSurfaceSection.kt`、`PlayerSheet.kt`；新增同目录 `PlayerCastDialog.kt`。

**Interfaces:** 保留 `UiIntent.MarkCurrentSegmentAsAd`；`PlayerCastDialog(state: CastState, mediaLabel: String, onDismiss: () -> Unit, onRefresh: () -> Unit, onSelectDevice: (String) -> Unit, onStopCasting: () -> Unit)`。

- [x] 加回投屏旁 Report 图标、可用性与内容描述，调用原 Intent。
- [x] 居中 Dialog：标题、影片标签、同 Wi-Fi 提示、可滚动真实设备行、错误/搜索/连接状态、刷新/关闭/断开按钮。
- [x] 在 PlayerSheetHost 单独处理 CastDevices，不再经 ModalBottomSheet，其他分支不变。
- [x] 定向只读复核；assembleDebug + diff 检查；检测 realme 后覆盖安装；记录哈希和未实测项。

## 实施记录

- 原因：`MarkCurrentSegmentAsAd` 仍由 PlayerViewModel 处理，保存路径含当前播放身份/位置快照、IO 指纹生成和结果提示；旧 UI 无调用者。仅恢复按钮，不新增规则写入逻辑。
- 图标保持可见，非 HLS、加载/准备/错误/下载修复/投屏连接中时禁用；规则管理入口保留。
- 真实设备列表合并当前连接设备，按 id 去重，以免重扫漏报后无法断开；设备连接中禁止重复选择，关闭只关闭窗口。
- 本次只读复核限定新 Dialog、右上按钮和接入，未扩展到历史工作区改动。
- 初次 `assembleDebug` 成功（4s），`git diff --check` 通过，realme RMX3161（bac2b38a）在线；等待定向复核后覆盖安装。
- 定向复核指出切集准备/失败时 presentedEpisode 可能仍是旧集，但设备选择实际使用 selectedPlaybackIdentity。核对原 ViewModel 后，将投屏标签改为 currentEpisode/selectedSource，与实际目标一致；其余未发现已证实缺陷。该修正仍只涉及 UI。
- 最终 `assembleDebug` 成功（2s），diff 检查通过；`adb devices -l` 确认 realme RMX3161（bac2b38a）在线，`adb -s bac2b38a install -r` 返回 Success。未清数据、未提交、未运行测试。
- APK SHA-256：`7259e4f66462685200253b6a440dc26803bd0427df9ba406f38033cd739b1b12`。TS 实际写入、实体电视连接和大字号显示未实测。
