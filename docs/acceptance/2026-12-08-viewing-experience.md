# iCinema 观影体验验收

后续片库二级页、详情、HLS线路筛选与全局交互修正，请以[最新验收说明](2026-12-08-ui-consistency.md)为准。本页保留第一轮交付记录。

重设计、独立审查及重要问题修复已完成，可以开始人工验收。最终 Debug APK 已覆盖安装到三星真机，27项设备测试全部通过，真实搜索、详情、首页续播和片库冒烟通过；真实视频画面也已实测记录。

## 安装与现有数据

- APK：`app/build/outputs/apk/debug/app-debug.apk`。
- 自动化测试 APK：`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`。
- 最新已覆盖安装并实测的设备：Samsung SM-A175F；包含最终准备提示及选集尺寸修复。
- APK SHA256：`3e28dcdc36f4324a20b28917ad2f5b9c8c2c4bcd1b7b18b4b2fd799db9f550dd`。
- 测试一直使用 `adb install -r`；未卸载应用、清数据或改 Room schema。现有收藏、历史、下载和缓存保持原身份。
- 当前 main 分支的全部修改尚未提交或推送，包括上一轮域名迁移。

## 人工验收路径

1. 打开首页：看到搜索入口、分类、最近更新；有历史时出现继续观看，没有历史时不显示空面板。
2. 点“搜索影片”，搜索 `WTO`，打开“WTO姐妹会”。搜索只显示真实结果及最近搜索，不显示固定热搜。编辑另一个关键词时，旧结果的分页与刷新不能改写输入。
3. 打开影片详情：主按钮为“立即播放”或“继续播放”；选源与选集位于同一区域；长标题可读，短集数按屏宽排列。简介可展开和收起；没有片源时按钮禁用。
4. 点主播放按钮：播放器横屏并保持深色；加载影片、准备首个片段和播放缓冲有明确反馈；出现错误时可重试。开播速度仍取决于片源和网络。
5. 播放一段后换集或换源，返回详情：主按钮与最新历史对应。回首页后从“继续观看”直达原影片、线路、集数和保存进度。
6. 打开片库：可进入收藏、观看历史、离线下载、分类管理；普通页面没有账号、猜你喜欢、广告规则维护入口。
7. 普通观看和投屏不新增、不恢复离线下载；只有主动选择下载才生成任务。退出播放器不暂停正在进行的主动下载。
8. 接收器可用时验证投屏：退出本地播放器仍能投屏，从浮层停止后停止该播放会话预取；本地播放器仍打开时停止投屏不能破坏本地播放。
9. 在系统明暗模式和大字体下检查：首页、搜索、片库与详情控件可达，播放器系统栏不覆盖按钮。

短数字集数的额外操作通过长按菜单提供；长标题选集行直接保留播放、投屏、下载操作。不需要进入规则管理或研究片源配置才能开始观看。

## 已执行验证

| 检查 | 结果与范围 |
| --- | --- |
| `./gradlew --max-workers=2 test` | Debug / Release 各66项通过，0失败、0错误 |
| `:app:assembleDebug :app:assembleDebugAndroidTest` | 构建成功；含最后准备状态及选集尺寸修复 |
| `:app:lintDebug` | 任务成功；报告仍有既有6 Error / 84 Warning，不能视为 lint clean |
| 独立只读审查 | 3项 Important，以及按实际影响提升的分页自动重试缺陷，均已修复并观察 RED→GREEN |
| 最终设备回归 | 三星真机 `OK (27 tests)`；包含真实缓存代理、内存Room下载记录、投屏生命周期、详情恢复、准备反馈、触控尺寸及页面交互 |
| 真实搜索与播放 | 真机搜索 WTO、打开详情、点击主按钮、实际解码出视频画面、返回后显示继续播放 |
| 真实网络耗时 | 该次首个TS约29秒，gateway共约36秒；不以单次样本保证开播耗时 |

设备测试覆盖320dp宽、160%字体、深色、网络错误、预热关闭、投屏停止保留本地会话；日期选集按钮与密集集数的最小触控尺寸均已通过。准备状态、准备文案和32dp图标先观察到预期失败，修复后全部 GREEN。

最终截图：[首页](assets/viewing-2026-12-08/home.png)、[搜索](assets/viewing-2026-12-08/search.png)、[详情](assets/viewing-2026-12-08/detail.png)、[片库](assets/viewing-2026-12-08/library.png)。[真实播放画面](assets/viewing-2026-12-08/playback.png)摄于准备提示与尺寸收尾前，解码链路未因这两项展示修复改变。

构建环境为 JDK17，`ANDROID_HOME` / `ANDROID_SDK_ROOT` 指向本机 Android SDK。详细执行记录见[实施计划](../superpowers/plans/2026-12-08-viewing-experience.md)。

## 复跑命令

先执行 `adb devices -l` 并确认设备为 `device`，再依次运行（替换 `<device>`）：

```sh
adb -s <device> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <device> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <device> shell am instrument -w -r -e class com.icinema.pages.player.PlaybackDownloadIsolationTest,com.icinema.pages.home.ViewingExperienceTest com.icinema.test/androidx.test.runner.AndroidJUnitRunner
```

应读取 instrumentation 输出中的 `OK (27 tests)`；shell 的退出码0不代表用例通过。仓库禁止代理自行启动模拟器；未连接设备时停在此步骤。

真实搜索的 Maestro 流程保存在本机 `~/.agents/cache/maestro-flow/iCinema-c7c075f0/com.icinema/entries/viewing/search-detail.yaml`，保留应用数据。执行技能为 [maestro-flow](/Users/work/.config/opencode/skills/maestro-flow/SKILL.md)。

## 证据与边界

- 详细日志目录：`/private/var/folders/xt/2xms00693_n2_0pz9nwwmnsr0000gn/T/opencode/`。
- `viewing-review-red.log` / `viewing-review-green.log`：独立审查缺陷的失败与18项通过记录。
- `viewing-cache-red.log`：旧缓存跨清单指纹过滤的失败；后续设备测试已通过此项。
- `viewing-polish-red.log`：准备状态、准备文案与按钮尺寸的预期失败。
- `viewing-final-device.log`：最终三星真机27项通过记录。
- `viewing-final-verification.log`：最新完整本地验证。lint报告在 `app/build/reports/lint-results-debug.html`。
- `viewing-final-smoke/`：最终首页、搜索、详情、片库完整Maestro冒烟及截图；`viewing-live-play/`、`viewing-live-resume/`：真实视频画面截图。
- instrumentation 使用测试专属缓存、偏好和内存Room，不读取或修改真实收藏、观看历史；真实冒烟则通过正常界面生成自身的搜索和观看记录。
- 未连接真实投屏接收器；已验证代理清单与分片传输、下载隔离、投屏状态生命周期，不能据此宣称真实电视兼容性通过。
- 缓存仍沿用整集预取及无总量上限的既有实现；下载页仍依赖影片详情接口，不能宣称有限窗口缓存或完全离线观看。
- 旧下载记录没有来源字段，无法安全区分过去自动生成与用户主动创建的任务，因此没有批量删除。
- 既有lint错误集中于未修改的 `NotificationHelper.kt`（通知权限、API26通知渠道）和 `values/themes.xml`（API27属性）；旧Android版本兼容性与通知权限行为未在本轮扩大修复。

## 取舍记录

- 维持当前分支并保护两轮未提交修改，未自动提交；需要后续按实际交付范围整理提交。
- 既有 Espresso 测试依赖由3.5.1更新为稳定3.7.0以适配当时在线的API37模拟器，不增加应用运行时依赖；代价是测试依赖图变化。
- 保留共享缓存、主动下载和广告过滤引擎；不为新界面重写代理，不通过清空旧数据来掩盖状态问题。
