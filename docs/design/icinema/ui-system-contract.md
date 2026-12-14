# iCinema 独立产品 UI 系统契约

状态：已授权实施的目标契约；实际代码覆盖和验证以[实施记录](../../acceptance/2026-12-11-product-ui-progress.md)为准。上位规范：[产品 UI 总纲](../../superpowers/specs/2026-12-10-product-ui-design.md)。

## 1. 模块定义与维护目标

实施者必须在项目代码里形成一套完整、独立、可引用的产品风格 UI 模块。默认用 `:app` 内 `com.icinema.ui` 的包边界实现，复用已有 `ui/theme` 和 `ui/brand`。

“独立”的验收含义：不启动播放器、不连接片源、不构造 ViewModel 就能预览和验证基础组件；调整一个语义令牌即可作用于使用它的页面；页面的业务动作仍由页面负责。当前单模块项目无需因此建立 `:designsystem`。

如以后其他应用确实要依赖它，再单独评估 Gradle 抽离；本次不预置多模块发布、代码生成或主题配置服务器。

## 2. 建议目录与职责

以下为目标结构；`Theme.kt`、`Color.kt`、`Type.kt`、`ui/brand` 已存在，其余按实际迁移需要创建。允许合并短文件，职责和公共入口必须保持。

```text
app/src/main/java/com/icinema/ui/
├── README.md                         # 使用、修改与迁移说明
├── theme/
│   ├── Theme.kt                      # 保留 iCinemaTheme；MaterialTheme + 扩展令牌
│   ├── Color.kt                      # 内部原始色 / 完整浅深 Material3 配色
│   ├── Type.kt                       # 唯一 Typography 定义
│   ├── ICinemaTokens.kt              # spacing / shapes / sizes / motion 类型和默认值
│   ├── ICinemaThemeExtensions.kt      # ICinemaDesign 只读入口与 CompositionLocal
│   └── PlayerOverlayTokens.kt        # 视频覆盖层专用语义；不创建全局第二套主题
├── brand/                            # 现有 Logo / MotionPolicy 资产边界
├── components/
│   ├── ICinemaScaffold.kt            # 页头、滚动内容、安全区的统一骨架
│   ├── ICinemaTopBar.kt
│   ├── ICinemaButtons.kt
│   ├── ICinemaPoster.kt              # 海报 / 缺图 / 加载占位
│   ├── ICinemaMediaRow.kt            # 历史、收藏、续看基础样式
│   ├── ICinemaSectionHeader.kt
│   ├── ICinemaStatusMessage.kt       # cached/offline/info/error
│   ├── ICinemaEmptyState.kt
│   ├── ICinemaSelectionChip.kt
│   └── ICinemaProgress.kt            # 静态进度与可交互时间轴外观
└── preview/
    ├── ICinemaComponentCatalog.kt    # 样板：全主题 / 全状态
    └── ICinemaPreviewData.kt         # 仅静态展示数据，无真实 URL / 网络
```

业务层继续拥有 `pages/widgets/EpisodePicker.kt` 的剧集区间算法、`pages/player` 的播放手势与回调流程、`cast/ui` 的设备状态适配和各页面 Content。只抽取它们共享的外观原语；不为整齐目录移动业务算法。

## 3. 依赖方向

```mermaid
flowchart LR
    Feature[pages / cast 的页面与业务适配] --> UI[ui.components]
    Feature --> Theme[ui.theme：MaterialTheme + ICinemaDesign]
    UI --> Theme
    UI --> Platform[Compose / Material3 / 现有 Coil]
    Preview[静态组件样板] --> UI
    Theme --> Brand[品牌令牌 / 平台资源桥接约定]
```

图中是目标依赖，不代表当前已接线。`ui` 不反向引用 `pages`、`cast`、Repository、Room、业务 Contract 或 ExoPlayer。品牌资源桥接不要求 Theme 依赖启动动画 Composable。

图片是唯一需要既有 Coil 支持的通用媒体能力。ICinemaPoster 可以调用 Coil 显示传入图片，但不得自己解析片源、拼鉴权或请求详情。需要 URL 处理时留在现有数据边界。

## 4. 令牌和主题入口

三层表达采用 Kotlin，不生成 CSS：

1. **原始值**：Color、Dp、Sp、时长；仅在 theme 内定义。
2. **语义值**：Material3 colorScheme / typography / shapes 和 ICinemaDesign 的布局、状态、播放器语义。
3. **组件默认值**：只在确实需要变体时设置，例如 PosterDefaults、MediaRowDefaults；引用前两层，不给每个属性机械建一层。

保留主题函数 `iCinemaTheme(darkTheme, content)` 的现有调用方式；其内部安装所有扩展 CompositionLocal，并明确 Material3 shapes。主题入口不能分成旧主题和新主题供页面随意选。

`MaterialTheme.colorScheme` 与 `MaterialTheme.typography` 是颜色和字体的优先读取入口；新增 `ICinemaDesign.spacing`、`.sizes`、`.motion`、`.statusColors`、`.playerOverlay`，只承载 Material3 未覆盖的产品语义。命名是设计建议，实施者可根据既有命名统一，但禁止两套来源。

推荐的最小令牌集合：

| 类型 | 必需内容 |
| --- | --- |
| Spacing | xxs 4 / xs 8 / sm 12 / md 16 / pageCompact 20 / lg 24 / xl 32 / xxl 48 |
| Sizes | touchMin 48 / primaryButtonMin 56 / iconSmall 20 / icon 24 / iconPlay 32 / posterMin 104 |
| Shapes | poster 12 / media 16 / group 20 / sheet 24 / chip 8 / button 16 |
| Motion | feedback 120 / enter 180 / exit 120 / expand 220；系统减弱动画覆盖 |
| StatusColors | warningContainer / onWarningContainer；其他复用 Material3 |
| PlayerOverlay | canvas / content / secondaryContent / action / onAction / panel / panelContent / track / controlScrim |

屏幕尺寸策略（如网格列数、双栏断点）由一个共享布局策略函数统一计算，输入可用宽高和 fontScale；不读取业务状态。页面只传约束，不重复写不同断点。

对日间 Logo、夜间 Logo、Compose primary/background 与平台 XML brand_primary/app_window_background 维护配对测试；允许 XML 与 Kotlin 各有必要数值，禁止无测试的手工漂移。brand_fold 保留专门资源角色，值按新放映橙总纲替换；当前青绿色值不是保留约束。

## 5. 公共组件契约

这些是接口语义，不是必须原样复制的 Kotlin 声明。公共组件应支持 Modifier、标准 enabled/selected、文字换行与清晰语义。

| 组件 | 输入 | 输出 / 回调 | 边界 |
| --- | --- | --- | --- |
| ICinemaTopBar | title、可选 onBack、actions slot | 返回和操作回调 | 二级页标题居中，64dp 内容高，左右操作对称预留；24dp 返回图标视觉框对齐正文左边缘，48dp 命中区外延12dp；不调用 finish / startActivity |
| ICinemaScaffold | topBar、bottomBar、status、snackbar、content slots | 向内容传递 PaddingValues | 唯一分配安全区归属 |
| ICinemaPrimaryButton | label、supportingLabel?、enabled、loading、variant、onClick | 一次点击回调 | standard minHeight56；详情compact minHeight48，低强调胶囊surfaceContainer底、30dp主色播放圆标、16dp图标、13sp标签及11sp同行时间；无进度保留槽位，不重复“从头播放”；长label自增高，loading不改变布局宽度，其他按钮外观不变 |
| ICinemaIconAction | label、icon、enabled、selected?、onClick | 有名称和状态的点击 | 最小 48，无标签图标不得使用 |
| ICinemaPoster | imageUrl?、titleForFallback、modifier | 图片加载 / 错误占位 | 单纯图片可装饰性；点击交给外层媒体组件 |
| ICinemaPosterCard | title、metadata?、imageUrl?、onClick | 查看详情回调 | 无 Video 模型依赖；名称和内容描述不重复朗读 |
| ICinemaMediaRow | title、subtitle?、imageUrl?、progress?、onClick、trailing slot | 行点击、尾部独立动作 | 默认平整行 + 分隔，无浮起外壳；行与尾部动作不同时触发；进度不造假 |
| ICinemaSectionHeader | title、actionLabel?、onAction? | 区块动作 | actionLabel 与回调必须成对 |
| ICinemaSelectionChip | label、selected、enabled、onClick | selected 语义 | 溢出有完整名称路径，最小触控区 |
| ICinemaStatusMessage | kind、message、actionLabel?、onAction? | 可选恢复动作 | kind 限 info/offline/cached/error/warning；不用通用红错误覆盖离线 |
| ICinemaEmptyState | icon、title、body、可选 action | 下一步 | 在短屏可滚动，不画虚构数据 |
| ICinemaProgress | progress?、状态文案 | 静态值 | null 可表达未知，不以 0% 假装已知 |

轻量展示对象允许定义在 UI 模块（例如 MediaRowUi），禁止引用 Video/DownloadTask 并把业务映射藏在内部。页面层负责 `Video → 展示参数`，不要在业务模型加入 Compose Color。

所有交互状态的颜色、边界、ripple 来自主题或统一 defaults。公共 API 不暴露随意 `backgroundColor`、`textColor` 作为常规参数；必要变体用少量命名 variant。特别场景可以有 slot，但不能通过 slot 逃逸样式约定。

## 6. 特殊组件归属

| 现有内容 | 迁移方式 |
| --- | --- |
| LibraryTopBar / PageHeader | 统一视觉原语；入口差异通过标题 / slot 表达，先兼容转发，再迁移调用方 |
| LibraryEmptyState / SimpleEmptyState / ErrorScreen | 合并到一个状态组件家族，保留是否有重试、是否离线的业务选择 |
| PosterArt / PosterCard / LibraryMediaRow | 图片原语和媒体卡片进入 ui.components；页面保留 Video / WatchHistoryItem 适配 |
| EpisodePicker | 按[V1.3交接](episode-panel-v1.3.md)演进共享内容：自适应网格/长名行、区间和滚动锚点、当前/历史标记；每项主体与更多各48dp以上独立命中；输出onPlay(id)/onMore(id)，保留原index。详情与播放器共享内容，不同Sheet/侧面板外壳；无内部导航、下载、投屏或历史写入 |
| PlayerSurfaceSection / Timeline | 保留 ExoPlayer 与手势交互；使用 playerOverlay 令牌；只抽取可独立预览的外观 |
| CastControls | CastState 映射留在 cast/ui；公共按钮 / 进度 / 状态消息来自 UI 系统 |
| DownloadTaskCard | task.canPlay / canPause / canResume 等判定留在下载 feature；容器与动作外观复用 |

兼容转发函数必须调用新组件，不能保留旧调色板；完成所有调用方迁移后仅删除本次确认无引用的重复定义。不要把未知来源的未提交文件当垃圾清理。

EpisodePicker默认采用紧凑变体：数字单行、最小行高48dp、间距6dp、无内部竖分隔线、普通格弱边界；当前项小图标与语义并存。完整历史/播放状态放外部说明行，不为每格预留第二行。主体和更多仍分别至少48×48dp且不重叠，长名及大字体允许自然增高；详情预览和全集内容使用同一视觉原语。

## 7. Inset、滚动与模态契约

- 每个边缘 inset 有唯一拥有者。App Scaffold 负责 top/bottom chrome，content 只应用所给 padding；不重复 statusBarsPadding / navigationBarsPadding。
- 顶部状态栏下连续使用页面底色，日间系统图标深色、夜间浅色。系统手势区不放点击目标。
- 输入页对 IME 只分配一次 inset；输入框保持可见，结果允许滚动，底部导航按当前系统行为处理。
- 详情投屏 mini controller 在内容 Column / bottom slot 中占高度，列表扣除此区域；不覆盖最后一个剧集。
- V1.3移除详情停靠工具区，最多三行预览、每集独立更多；全部选集竖屏近全屏Sheet/横屏侧面板。标题与关闭固定、正文可滚动，大字体矮屏仍能访问末集和更多。按上下文保留范围/锚点，真正播放目标变化时重新定位；电视控制器始终映射实际CastState。完整规则见[V1.3交接](episode-panel-v1.3.md)。
- Sheet 大字体时可滚动，动作可达；Dialog 焦点进入合理元素，关闭回到触发点。
- 删除和清空维持各自真实后果及确认，不把所有操作抽成一个含糊的“清除”按钮。

## 8. 可访问性与性能

- 标准 Button/IconButton/NavigationBarItem/Switch 优先。自绘播放器时间轴需提供 progress range / setProgress 等价语义或同等可调控替代，不能只保留 pointerInput。
- 每个独立图标操作有名称，播放/暂停随状态变化；选中项暴露 selected，开关暴露 checked，禁用时不触发。
- 点击区域最小 48 × 48dp，扩大的命中区不能覆盖邻居。视觉小的图标不等于命中区可小。
- 骨架无焦点；图片有邻接片名时不重复朗读；错误状态可适度播报，250ms 播放进度不能持续打断 TalkBack。
- 稳定 key 使用既有业务身份。不要因组件抽离把 player clock 放进整个页面状态，引发全树高频重组。
- 继续使用 Lazy 容器、Coil 尺寸约束和现有预加载策略；UI 换肤不追加网络探测、高清背景下载或模糊滤镜。

## 9. 必需的模块自说明

后续实施者必须创建 `app/src/main/java/com/icinema/ui/README.md`，至少说明：

1. 主题如何安装、页面如何读令牌和引用组件。
2. 改主色 / 字阶 / 海报圆角 / 按钮高度 / 播放遮罩各去哪个文件。
3. 新页面如何复用 Scaffold、状态、图片和操作。
4. 哪些视觉值允许作为局部内容尺寸，哪些禁止散落在 feature。
5. 现有兼容入口和退役状态，以及所有组件的可访问性约定。
6. 平台品牌 XML 同步方式、预览入口与测试命令。

示例仅使用静态展示数据，不在 Preview 构造 Hilt/Room/播放器。预览支持日间、夜间、1.0/1.3/2.0 字号和主要状态，可复用项目已有 Preview 手段，不要求安装截图测试库。

## 10. 模块完成标准

- 改 primary 时，全应用主按钮、选择状态、导航和品牌桥接遵循同一映射。
- 改 spacing/shape 时，迁移后的对应组件统一变化；没有页面级复制实现。
- UI 包无业务依赖；至少海报卡、媒体行、状态消息、选中标签和按钮可独立预览。
- 浅深色表定义完整；没有默认紫色漏出；播放器覆盖层不随系统日间变成白底。
- 所有旧公共入口都已迁移或通过有说明的兼容转发复用新实现。
- 存在模块 README、组件目录和实际验证证据；仅新增一个空包或 Tokens.kt 不算完成。
