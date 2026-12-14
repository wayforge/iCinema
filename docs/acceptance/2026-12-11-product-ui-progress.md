# Android产品蜕变执行记录

计划：`docs/superpowers/plans/2026-12-10-product-ui.md`。用户完整授权本地实现与验证，交付可人工验收版本，不提交/推送。以已确认V1.3紧凑选集及详情最新美化为准。

## APK

[iCinema Debug APK](../../app/build/outputs/apk/debug/app-debug.apk) · `com.icinema` · 版本 `1.0` (`versionCode 1`) · 最低 API 24。2026-12-14最新配色版已构建，但adb无在线设备，尚未安装。此前单行选择版曾在realme RMX3161覆盖安装；覆盖安装要求原包签名一致。

SHA-256: `756445f33dcf09560d488bba8bcea34c085c2e4850d7d99e0e98645b6c93829c`

### 2026-12-14：播放进度条配色（未安装）

- 底轨由暖灰#A29A8E调整为灰蓝#8F949C；缓存从共用次要文字色改为专用bufferedTrack令牌#85C9E8（明亮浅蓝）。已播放/滑块仍为暖橙#FFB38A，通过色相、已有粗细和滑块区分。
- 缓存/底轨的计算对比度从1.39:1提升为1.67:1，底轨在纯白视频叠加72%黑色控制遮罩后的对比度为3.027:1，保留原有3:1边界约束。该计算不代表实际观感验收。
- 只修改两处配色/令牌，不改缓存进度数据、绘制顺序或拖动逻辑。`assembleDebug`成功（19s），`git diff --check`通过；按既有要求未运行测试。
- `adb devices -l`为空，未安装、未启动模拟器、未清数据、未提交。待连接设备覆盖安装并人工检查明暗影片下的三层区分。

### 最新人工验收版：倍速与线路单行选择

- 四档倍速改为单行等宽，标签1x/1.25x/1.5x/2x；线路同样在设置内单行横向列出，真实当前项高亮并自动可见。极窄/大字时横滑，不缩小48dp点击区。
- 选择线路直接发送原SelectSource，设置保持打开，重复点当前线路不重载；删除独立线路弹层与失去用途的Sources模式。空列表/下载修复禁用保持明确，广告过滤仍保留。
- 独立静态复核未发现已证实缺陷；最终 `assembleDebug` 成功（2s）、`git diff --check` 通过，realme RMX3161（bac2b38a）覆盖安装 Success。
- 未清数据、未运行测试、未提交；新布局、实际线路切换和大字号仍待人工验收。

### 上一人工验收版：播放设置右侧紧凑面板

- 设置改为与选集一致的物理右侧40%、全高、左侧20dp圆角，240ms滑入/180ms滑出；共用原有窗口配置，保留安全区。
- 移除设置内选集，右上选集快捷入口不变；按最后要求保留紧凑型广告过滤，与切换线路同组。保留四档倍速和两个开关，组距8dp、点击区至少48dp。
- 关闭移到页头；左侧空白/返回也可关闭，切换线路和广告过滤均在退出动画完成后执行原入口。右上标记广告不变。
- 最终 `assembleDebug` 成功（5s）、`git diff --check` 通过，realme RMX3161（bac2b38a）覆盖安装 Success。未清数据、未运行测试、未提交；动画、实际跳转与大小字号待人工验收。

### 上一人工验收版：播放设置轻量影院风

- 播放设置改为与投屏一致的居中深色圆角 Dialog；暖橙倍速单选、轻底开关分组和导航行。主体滚动、关闭按钮独立，保留48dp点击区。
- 四个倍速值、自动连播/手势跳转、切换线路/选集/广告过滤入口及禁用条件不变；未修改播放、投屏或设置存储。
- 定向静态复核未发现已证实缺陷；`assembleDebug` 最终成功（1s），`git diff --check` 通过，realme RMX3161（bac2b38a）覆盖安装 Success。
- 未清数据、未运行测试、未提交。实际视觉、横屏/大字号、TalkBack及操作效果待人工验收。

### 上一人工验收版：播放页广告快捷入口与投屏 Dialog

- 补回右上投屏按钮旁的 Report 图标，语义为“标记当前片段为广告”，复用 `MarkCurrentSegmentAsAd` 的原有身份/进度快照和 IO 保存流程，未重写广告识别逻辑。
- 播放器设备选择从底部 sheet 改为居中深色圆角 Dialog，显示影片/集数/线路和真实设备；保留刷新、搜索/连接状态、空态、错误、断开及关闭。主体滚动、底部操作独立，不展示示例假设备。
- 详情页、首页投屏和选集侧栏不变。最终 `assembleDebug` 成功（2s），diff 检查通过；realme RMX3161（bac2b38a）覆盖安装 Success。未清数据、未运行测试，TS 实际标记和实体电视连接待人工验收。
- 定向复核后，投屏影片标签改为与原设备选择行为一致的 currentEpisode/selectedSource，避免切集过渡期显示旧集而投屏新集。没有改动业务投屏目标或播放时序。

### 最新人工验收版：播放选集轻量影院风

- 标题半粗、页头增加留白，关闭图标弱化（仍 48dp 点击区）；分区暖橙短下划线与细分隔线拉开层次，避免每次切区都强制将当前 Tab 推到最左侧。
- 普通集数使用更轻的深色底和 8dp 圆角；当前集使用暖橙轻底、橙色文字/边框及播放图标。数字开启等宽数字特性，列数按实际字宽为当前集图标预留空间。
- 保留右侧 40%、上下全高、左上/左下 20dp 圆角和全部业务交互；未改共用分页或详情页。
- `assembleDebug` 成功（2s），`git diff --check` 通过；realme RMX3161（bac2b38a）覆盖安装 Success。未清数据、未运行自动化测试；实际视觉待人工验收。

### 播放页独立选集面板（本轮）

- 后续人工反馈：顶部没有延伸进状态栏，需左上/左下圆角。只读真机 dumpsys 证实 Dialog 高 915px、屏幕高 1080px；实际 Compose 1.7 的非默认宽度分支按去掉系统栏后的 Configuration 测量并回写窗口大小。现改为显式全屏窗口约束与系统栏 inset 策略，增加物理左侧 20dp 圆角，保留内容安全区。
- 全高/圆角修正版：`assembleDebug` 成功（3s），`git diff --check` 通过；realme RMX3161（bac2b38a）覆盖安装 Success。未清数据、未运行测试；修改后实际窗口与圆角效果待人工验收。
- 播放页独立右侧 40% 宽、全高滑入面板；左侧 60% 视频可见。使用播放器恒暗色彩，保留安全区，关闭弹窗默认全屏暗遮罩。
- 精简为标题/关闭、区间 Tab、剧集；点集、左侧点击和返回请求关闭。选集使用原 EpisodeTarget/SelectEpisode，播放/下载/投屏业务未修改。
- `EpisodePagerState.kt` 提取两页共用的分页、区间导航、身份定位和浏览位置恢复；详情页仍使用原选集外观与 70% 弹层。
- 定向复核后修正 RTL 物理右对齐及右侧安全区；最终 `assembleDebug` 成功（3s），`git diff --check` 通过。存在一条状态栏旧 API 弃用警告，不影响编译。
- `adb devices -l` 确认 realme RMX3161（bac2b38a）在线，`adb -s bac2b38a install -r` 返回 Success；未清数据。按用户要求未运行自动化测试，实际动画、焦点、切集和系统栏表现交由人工验收。

### 上一人工验收版：选集分页

- 标题分割线下方留白由 8dp 改为 4dp，区间分割线下方留白由 16dp 改为 8dp。
- 使用现有 Compose HorizontalPager，按区间左右滑动并与 Tab 同步；每页独立保存纵向位置。首集、末集和回到续看跨页定位，更多和播放仍用原剧集身份。
- 快捷操作组使用更明显的底色和边框，首末集也有独立按钮背景，中间续看保留强调色。
- `assembleDebug` 成功，已在 SM-A175F 上覆盖安装；未运行测试，待人工验收。

### 最新人工验收版：选集弹层细化

- 首集、回到当前/续看、末集改成带图标的快捷操作组，突出中间定位按钮，点击平滑滚动。
- 区间改为首页同款文字＋短下划线 Tab，增加导航、区间和列表之间的留白。
- 关闭弹层自身窗口的导航栏对比度遮罩，导航栏设为透明，内容仍保留底部安全区；背景绘制延伸到导航区。
- `assembleDebug` 成功，已用 `adb install -r` 覆盖安装；遵照用户要求未运行测试，实际视觉和导航栏表现待人工验收。

### 最新人工验收版：页头与选集调整

- 搜索、片库页头与首页共用左对齐 Logo＋文案布局。
- 详情“全部选集”入口右对齐，增加箭头和按钮底色。
- 全集弹层高度限制为屏幕的 70%；统一底色、标题与片名、分隔线、紧凑区间按钮及剧集选中边框，向原型样式靠齐。保留原选集、滚动定位和更多动作。
- 按用户要求仅运行 `assembleDebug`（成功），随后在 SM-A175F 上 `adb install -r` 覆盖安装成功；**本次不运行测试，待人工验收**。以下自动化结果及截图属于调整前版本，不证明本次视觉效果。

## 基线与决策

- 工作区main，初始仅未跟踪`.DS_Store`，不触碰。
- 首次Gradle失败为JDK17发现问题；复用Homebrew已有JDK17后`testDebugUnitTest :app:compileDebugAndroidTestKotlin`退出0。
- 基线124个JVM测试通过，24个suite，失败/错误/跳过均0。
- `adb devices`存在真实设备，不启动AVD、不清用户数据。
- Ruling: 在当前分支实现而非技能默认worktree；仓库指令与用户工作区优先，代价是变更留在未提交工作区，使用文件范围与测试保护。
- Ruling: 不新增存储字段或重写播放/下载/投屏引擎；确需补全的展示数据沿既有接口传递，业务身份保持不变。
- 只读链路审查发现需要修复的真实接线问题：任意集投屏修改详情选中项、打开投屏即提前prepare；播放器选集中断当前进度；未完成历史因30秒/95%阈值被丢弃。对这些做最小必要修复与回归，不扩展业务功能。

## 任务

- [x] 1 主题、品牌桥接、布局令牌。独立复核的选集对比度问题已修复并复核，最终144 JVM/variant + 真机品牌5项。
- [x] 2 无业务依赖的共享组件、样板、语义测试。19项真机测试通过，独立复核通过；测试fixture参数小问题随下阶段修正。
- [x] 3 首页、搜索、片库迁移。57项真机测试通过，144 JVM/variant；标题层级复核通过。超宽限宽小项暂列遗留。
- [x] 4 详情与共享选集、任意集操作。
- [x] 5 收藏、历史、下载、分类、过滤工具。
- [x] 6 播放器恒暗控制、无障碍及共享选集接入。
- [x] 7 已执行全量验证、独立复核并交付 APK、人工验收说明与证据；设备套件尚未全绿。

## 接口预检

| 生产→消费 | 决策 |
| --- | --- |
| Task1→2/3/4/5/6 | 保留iCinemaTheme，唯一MaterialTheme与ICinemaDesign扩展，平台品牌同步 |
| Task2→3/4/5 | 无Video等业务依赖；旧入口可兼容转发 |
| Task4→6 | EpisodePicker共享UI，源/index由feature持有，onMore不选中/播放 |
| Task6→7 | PlayerChrome与progress保持分离；普通模态仍读系统主题 |

## 验证记录

后续逐任务追加命令、结果、偏差及剩余范围。HTML验证不替代Android验证。

- Task1实现后：`test :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin`通过；debug/release各143项JVM测试通过（比基线新增19）。
- Task1真机：`connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.icinema.ui.brand.FoldedFilmBrandAssetTest`退出0，5项通过，包含Logo资源及Compose/XML浅深配色。尚未代表整App视觉通过。
- 色彩校准：保留批准的配色；日间primary在最深容器上略低于4.5，禁止作为此处小字。播放器遮罩72%满足次要文字/轨道在纯白画面上的对比。
- 初始lint（主题后、页面前）命令退出0但报告6 Error / 80 Warning：NotificationHelper的API26启动兼容性和通知权限、基础themes.xml的API27属性。记录为真实遗留项，不把退出0称为lint无错误；启动兼容性/权限安全纳入收口必要修复，不扩展通知能力。
- 启动安全补充已修：API26以下跳过渠道创建，API33无通知权限直接退出且防御撤权竞态，不新增权限。API27系统栏属性移入版本资源。拒绝权限测试先实际失败后通过；与品牌共6项真机测试通过，JVM144/variant通过。当前lint 0 Error/83 Warning；未运行API24真机，不把静态guard称为低版本设备验证。
- Task3首页/搜索/片库初轮55项真机测试通过；审查要求修正区块/品牌字阶，目前正在修复。实际安装打开首页，联网片源及海报已显示，查看手机截图；不代表播放/投屏已验收。
- 设备安装说明：阶段instrumentation结束后目标包不在设备；为了截图与人工路径明确使用`adb install -r`安装当前debug APK。不执行清数据/卸载命令；最终交付同样应保留覆盖安装路径。
- 独立复核进一步确认启动/权限修复无已知缺陷。Task3超宽窗口限宽已补齐：搜索输入、历史、结果网格和片库共享1200dp内容上限，布局策略测试覆盖手机、1240dp和1600dp。实体大屏尚未验证。
- Task5已迁移收藏/历史、下载、分类和广告工具。设备回归首轮32/33通过，唯一失败为历史测试未找到Compose界面；无代码变化重跑收藏/历史/下载UI套件10/10通过。当前JVM每variant 148项通过；表单旋转状态调整后将随最终版本重跑。在线/离线像素对照、大字号与手动操作尚未验收。
- Task5独立复核仍发现三处待收口：正则错误要贴近字段、片段只显示有效播放控件、不完整任务须与已下载分组。已新增直接验证真实规则存储、原生片段控件和部分下载行为的回归用例。
- Task5复核：上述三项已修正，定向设备回归通过。清空对话框明确同时移除广告规则和最近识别记录；仅有识别记录时暂无清空入口，此项保留为低优先级。
- 数据保留：早期 Gradle 的 `connectedDebugAndroidTest` runner 配置含 `uninstall_after_test: true`；不能确认早期运行保留了原有设备数据。后续改用 `adb install -r`（测试包另加 `-t`）和直接 instrumentation，避免 runner 卸载。
- 集成候选版：`assembleDebug assembleDebugAndroidTest test lint` 退出 0；Debug、Release JVM 各 153 项通过，Lint XML 为 0 error、84 warning、1 hint。其后代码有改动，最终证据另记。
- 真实在线播放：Samsung SM-A175F / Android 16 上，Maestro 搜索《WTO姐妹会》、打开详情、进入播放、观察到「暂停」状态并返回详情，1/1 通过（45 秒）。该次运行使用集成候选版；只覆盖一个真实在线片源。
- 首次全量真机回归 208/210：失败为「首页搜索提交后焦点未离开输入框」和「窄屏 2× 长时钟读数溢出」。后续明确将搜索提交焦点移到页头，给长时钟保留实际量出的列宽。收藏页补了加载占位与查看箭头；首页分类的批量操作移到显示数量说明下方。
- 投屏交接补测：排队暂停和跳转不能影响新会话；重选仍在电视上播放的同一集保留原会话。若被取消的替换已经提交到渲染器，则按被替换前的时间和暂停状态恢复。真机替身用例先复现恢复超时，修复后通过；实体电视仍需验收。
- 交付 APK 构建：`assembleDebug assembleDebugAndroidTest test lint` 退出 0；Debug、Release JVM 各 153/153，无跳过；Lint XML 为 0 error、84 warning、1 hint。首轮同一 APK 的设备回归 213/214；下载确认测试在菜单关场动画期间点击了对话框。仅更新测试，等待菜单退出后再确认，APK 哈希保持一致。
- V1.3 HTML 原型复跑 `verify-prototype.js`：30/30 断言通过，含 990 个页面布局组合和 36 个选集面板组合。此项只验证参考原型。
- 交付前末轮设备回归：**212/214**（251.5 秒）。下载确认、选集范围和嵌套更多用例通过。两项剩余失败：`fullPickerRestoresFocusToTheTriggerOrItsOwnCloseButton` 当时找不到「关闭选集」焦点节点；`sidePanelKeepsCloseAndLastEpisodeReachableAtDoubleFont` 在 2× 字号侧栏中判定「第100集更多」未显示。两项曾在同一 APK 的其他轮次通过，原因尚未确认，保留为人工验收重点。

## 交付 APK 真机取证

Samsung SM-A175F / Android 16，日间主题，Maestro 两条完整流程均通过：

- **真实播放（43 秒）**：搜索 `WTO` → 打开《WTO姐妹会》→ 播放 `20241231`，截图可见实际视频帧、暂停控件及 `00:04 / 42:56` → 返回详情。只代表这一个真实片源。
- **详情与片库（60 秒）**：查看简介和选集预览，打开收藏、历史、下载管理和首页分类，再返回片库；未执行删除、清空、下载或分类保存。

[首页](assets/product-ui-2026-12-11/home.png) · [搜索](assets/product-ui-2026-12-11/search-results.png) · [详情与选集](assets/product-ui-2026-12-11/video-detail.png) · [真实播放](assets/product-ui-2026-12-11/real-playback.png) · [返回详情](assets/product-ui-2026-12-11/playback-returned-detail.png)

[片库](assets/product-ui-2026-12-11/library-refined.png) · [收藏](assets/product-ui-2026-12-11/favorites.png) · [历史](assets/product-ui-2026-12-11/history.png) · [下载管理](assets/product-ui-2026-12-11/downloads.png) · [首页分类](assets/product-ui-2026-12-11/categories.png)

## 未覆盖项

- 未做 API 24 设备启动、实体电视 DLNA、TalkBack 实际朗读、真实整集下载后断网播放。替身传输、受控 HLS 和 Compose 语义用例各自只证明对应行为。
- 未完成全部页面在 360/412/768dp、1.0/1.3/2.0 字号、日/夜主题的交叉验收；自动化含窄屏和大字体专项用例，截图仅代表取证设备与实际拍摄状态。
- 已知低优先项：广告过滤只有近期识别记录、没有规则时，暂无单独清空入口。

## 复跑方式

使用已安装的 JDK 17。在本机可将 `JAVA_HOME` 和 `-Dorg.gradle.java.installations.paths` 都指向 `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`。

```sh
./gradlew assembleDebug assembleDebugAndroidTest test lint
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r -e timeout_msec 45000 com.icinema.test/androidx.test.runner.AndroidJUnitRunner
```

设备命令只在已连接设备上执行；连接多个设备时用 `adb -s <序列号>` 指定目标。Instrumentation 以最后的 `OK (N tests)` 或失败汇总为准；Lint 以 `app/build/reports/lint-results-debug.xml` 为准。

## 迁移范围

| 界面 | 实施内容 | 证据类别 |
| --- | --- | --- |
| 首页、搜索、片库 | 品牌页头、海报网格、分类与底栏、搜索输入/结果、投屏控制器占位 | Compose 与真机；真实首页片源及搜索结果 |
| 详情、选集 | 固定海报和紧凑主按钮；按实际历史解析播放目标；独立剧集更多；全选集记住范围与视口 | Compose 与真机；真实影片详情；范围、长标题和焦点用受控列表验证 |
| 收藏、历史、下载、首页分类 | 平整媒体行、真实进度、下载分组、批量分类说明和保存 | Compose 与真机；下载恢复用受控 HLS 和隔离数据验证 |
| 播放器、广告过滤、片段预览 | 恒暗控制层、绝对时间轴、选集与设置；规则字段错误、单片段控制与回退 | Compose 与真机；一个真实在线节目、受控播放和广告验证 |
| 投屏 | 设备选择及真实会话确认；防止迟到请求、进度和控制错绑 | 真机上用模拟 DLNA 传输验证；未连接实体电视 |

UI 维护入口：[共享组件、令牌与边界](../../app/src/main/java/com/icinema/ui/README.md)。播放器控制带和进度条遵循 Android 原生可点击面积；全选集沿用真实窗口的模态和滚动，宽度与网页预览容器随系统安全区不同。差异按[人工清单](2026-12-11-product-ui-manual.md)检查。
