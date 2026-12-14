# Player Settings Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans inline. 用户已指定直接编码、编译安装、人工验收，不增加测试、提交或审批步骤。

**Goal:** 播放设置统一为轻量影院风，不改变功能。

**Architecture:** 将现有私有设置弹窗提取为同包内部 `PlayerSettingsDialog`，保持调用签名；由播放器令牌驱动独立展示，复用原有 Intent 与回调。

**Tech Stack:** 现有 Kotlin、Compose、Material3。

**Spec:** `docs/superpowers/specs/2026-12-11-player-settings-design.md`

## Global Constraints

当前分支；不新增依赖、不清数据、不跑自动化测试、不提交。保护此前未提交修改。检测 realme 在线后才覆盖安装。

## Review Focus

- 倍速只使用原有四个值，单选语义及勾选反馈一致。
- 两个开关由整行处理点击，子 Switch 不重复响应。
- 缺少当前集或需下载修复时禁用切换线路、选集，广告过滤管理入口不受影响。
- 入口先关闭再执行原有回调；关闭本身不影响播放。
- 大字号、短横屏允许主体滚动，不遮住关闭按钮；恒暗文字与控件可读。

### Task 1: Settings dialog

**Files:** 新增 `app/src/main/java/com/icinema/pages/player/ui/PlayerSettingsDialog.kt`；从 `PlayerSurfaceSection.kt` 移除旧私有弹窗和专用导入；更新 UI README 和人工验收记录。

**Interfaces:** `PlayerSettingsDialog(chrome: PlayerChromeUi, onDismiss: () -> Unit, onIntent: (PlayerContract.UiIntent) -> Unit, onOpenAdFilter: () -> Unit)`，返回 Unit，保持调用处不变。

- [x] 实施居中深色外观、暖橙倍速、轻底开关与导航行，保持全部业务回调。
- [x] 静态核对 Review Focus，检查 `git diff --check`，执行 `assembleDebug`（不运行测试）。
- [x] `adb devices -l` 确认 realme，`adb -s bac2b38a install -r app/build/outputs/apk/debug/app-debug.apk`，登记 SHA-256 和未实测边界。

## 实施记录

- 仅提取并美化设置展示，调用签名、四个倍速值、两个开关 Intent、入口禁用条件和关闭时机均保持。
- 沿用投屏 Dialog 的宽高约束、24dp内边距和播放器令牌；倍速单选语义、勾选占位固定，开关整行处理、子 Switch 无点击回调。
- 流程约束：按用户既有要求在当前分支直接修改，不新建 worktree、不提交、不跑测试；静态复核与编译不等同真机交互验收。
- 独立定向复核未发现已证实缺陷，确认原回调、单选与开关语义保留；实际横屏/大字/TalkBack 未验证。
- 初次 `assembleDebug` 成功（4s），最终构建成功（1s），`git diff --check` 通过。`adb devices -l` 确认 realme RMX3161（bac2b38a）在线后，覆盖安装返回 Success。
- APK SHA-256：`68faec23e7ad30c0508ecfba04b5ed12b100f740534b802b8f1825ddddbdcefd`。未清数据、未运行测试、未提交。

## Task 2: 右侧滑入与紧凑化

**Files:** `PlayerSettingsDialog.kt`、`PlayerEpisodePanel.kt`、新增 `PlayerSidePanelWindow.kt`，均在 `app/src/main/java/com/icinema/pages/player/ui/`。更新 `PlayerSurfaceSection.kt`、`PlayerContent.kt` 全屏接线，保持经 `PlayerActivity.kt` 打开广告管理的回调；更新 `app/src/androidTest/java/com/icinema/pages/player/PlayerControlsAccessibilityTest.kt` 的旧入口断言。

- [x] 提取选集的窗口配置供两面板共用，不改配置；传入真实 isFullscreen；设置新增右侧40%全高/左圆角/进退动画，关闭完成才导航。
- [x] 删除设置内选集入口；按用户最后修正恢复紧凑广告管理，与切换线路同组；缩小间距与行padding，保留48dp点击区及滚动/换行；更新旧断言但不运行测试。
- [x] 定向静态复核、`git diff --check`、`assembleDebug`；检测realme后覆盖安装并记录哈希和人工验收边界。

窗口配置按原函数原样移至 `PlayerSidePanelWindow.kt`，选集只替换调用。设置关闭使用状态门闩防重复，切换线路/广告管理排队在滑出后执行；真实全屏标记从UiState经PlayerContent传入。没有删除广告管理Activity或过滤业务。

执行期间用户要求恢复广告过滤入口，已恢复其回调链，采用与切换线路同一分组的48dp紧凑行；选集仍不在设置中。窗口/动画/全屏传递经独立静态复核未发现已证实问题；最终广告回调由主执行者沿Activity→Content→Surface→Settings完整核对。未运行测试，后续编译与安装记录见下。

最终 `assembleDebug` 成功（5s），`git diff --check` 通过；`adb devices -l` 确认realme RMX3161（bac2b38a）在线，`install -r` 返回 Success。APK SHA-256：`b7e7bced58e4a182a232acfabf6eb1e360cc57859c23d1f7cfe22dbaae0644b2`。未清数据、未跑测试、未提交；最新滑入/退出、广告管理跳转、字号与窗口实际效果待人工验收。

## Task 3: 倍速与线路单行直接选择

**Files:** `PlayerSettingsDialog.kt`（两种单行选项，共用紧凑视觉）、`PlayerSurfaceSection.kt`/`PlayerContent.kt`（sourceKeys/selectedSourceKey传递）、`PlayerSheet.kt`/`core/PlayerContract.kt`（移除失去入口的Sources弹层）；更新旧UI测试断言与验收记录。

- [x] 将四档倍速改为实测文字宽度的等宽单行LazyRow，最小48dp；溢出横滑不换行。共用单选选项，保留暖橙边框和短线。
- [x] 线路LazyRow用真实key/选中key并滚动到当前项，直接SelectSource不收起设置；空态、禁用、重复选中不重载。移除旧线路弹层和模式。
- [x] 静态复核来源和回调；编译与diff检查，不运行测试；检测realme后覆盖安装并记录哈希。

注意：原ViewModel会按sourceKey查找真实线路并按原规则恢复集数/进度，未修改此逻辑。线路key来自state.playSources；只把展示所需的字符串列表传入设置，不把全部剧集数据纳入chrome。

使用同一个单行选择器，倍速按文字实测最小宽度与可用宽度四等分中的最大值布局，线路项按完整标签宽度布局；两者均在选中项未完整可见时滚动到该项。不将选中态乐观写入本地，线路选择由真实UiState确认。

独立静态复核未发现已证实缺陷；全仓无旧Sources模式或onSelectSource残留。初次编译成功（5s，触发未修改的PlayerViewModel第529行“条件恒真”警告），最终 `assembleDebug` 成功（2s），`git diff --check` 通过。realme RMX3161（bac2b38a）在线并覆盖安装 Success。APK SHA-256：`7f00a77b5e2281435036c4676c57a300977d84e841114865ab12f38da63797a1`。未运行测试、未清数据、未提交；单行视觉、线路实际播放切换和大字号表现待人工验收。
