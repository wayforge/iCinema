# V1.3 详情与共享全集面板：App 交接

日期：2026-12-11。用户已确认方案 A、最多三行预览、跟随续看位置和共享面板，授权先记录交接、再制作 HTML 草稿。本文件覆盖 V1.2 的先选后播、停靠工具栏和详情切源规则。Android 尚未实施。

## 用户可见行为

- 海报信息区保留紧凑播放入口，进度融入按钮：`续播第50集 · 15:25`。有无历史使用同一按钮结构；同字号、同布局断点预留相同行数，不增减“上次已看”独立行。大字体允许整区重排，不能用裁切维持假稳定。
- 点剧集主体一步播放；每集独立 `⋮` 打开该集的下载、投屏、复制，能力不足则隐藏对应项。两个命中区各至少48dp，不嵌套可点击组件，不同时触发。
- 单条用整行，少量全部展示短名网格；短名手机默认约3列，大字体减列。长名（日期、期号、特别篇）用单列完整信息行，不能按分类推断布局。
- 详情最多三行剧集。容量由实际列数 × 3 决定，超出才显示“全部N集”。大量长名也最多三行。围绕续看目标取连续窗口，靠首末时补齐；100集看到50集、三列时示例47–55。首次无历史从首集开始。
- 50未完成续播50；只有真实 `completed` 为真且有下一有效条目时才默认51。末集完成仍停留末集、标“已看完”，不循环到首集。不可由点开过、百分比猜测已完成。
- 详情取消线路切换 UI，使用既有恢复链确定的有效 sourceKey。HLS过滤不等于只剩一条；多源仍可存在。播放器原有选源能力保留，切源后的定位以新源为独立上下文，不静默跨源映射同数字。

## 共享内容与展示外壳

`EpisodePicker` 演进为共享选集内容，不另造详情和播放器两套网格。建议落在 `com.icinema.ui.components.episodes`；沿用 `:app` 包边界，具体命名可适配项目约定。

| 层 | 接收 / 输出 | 不承担 |
| --- | --- | --- |
| 共享内容 | `items: List<EpisodeItemUi>`、`currentId?`、`resumeId?`、浏览状态、能力；`onPlay(id)`、`onMore(id)`、`onBrowseChange` | ViewModel、Repository、下载、投屏、Activity、历史写入 |
| 展示外壳 | 竖屏近全屏底部 Sheet；横屏右侧面板；关闭和焦点恢复 | 目标推断、历史恢复、自动切集 |
| feature 适配 | `Video / PlaySource / WatchHistoryItem / CastState → 展示值`；将动作接到既有 Contract | 重写主题、复制网格与定位算法 |

`EpisodeItemUi` 至少有稳定 `id`（影片ID + sourceKey + 原episode.index）、真实 `title`、用于展示的短标签、当前/历史标记、可用动作。**数组位置只用于窗口、范围及滚动；发给业务必须为原 index**，不把1-based演示集号带入真实0-based或稀疏index。

`EpisodeBrowseState` 为 UI 状态：上下文 key、range、firstVisibleItemId、offset、是否主动浏览。内容变化校验 ID；不存在时回到合法目标并说明。首次详情定位恢复目标，首次播放器定位实际当前集；同一上下文关闭再开保留浏览位置。更换影片/源重置；真正播放目标改变则播放器下一次打开定位新当前集，取消菜单、下载和普通重绘不重置。保存范围与列表锚点，不把它写成观看历史。

## 面板交互

- 竖屏详情用近全屏底部面板；横屏播放器右侧面板保留视频。标题/关闭固定，内容单一纵向滚动，大字体矮屏导航进入滚动内容，不能挤没列表。
- 范围复用 `EpisodePickerSupport.kt`：≤24不分段，25–100每20，101–500每50，更多每100。范围按列表位置计算，标签采用真实标题/位置，不重编号；范围条横向可滚动，进入时当前范围可见。
- 提供首集、末集、回到续看（播放器为回到当前）。首次定位目标必须实际进入可视区；仅选中范围不算定位成功。
- 点主体：详情发既有 `SelectEpisode(index)` 并走原 `onOpenPlayer`；播放器发 `PlayerContract.UiIntent.SelectEpisode(index)`，按既有切集逻辑关闭面板。点正在播同集只收起面板，不重置进度。浏览、关闭、更多不改变本机或电视媒体。
- 更多菜单捕获不可变 `EpisodeTarget(videoId, sourceKey, episodeIndex)`，后续确认一直使用它；不借用“当前播放集”可变变量。菜单关闭返回原位置及触发按钮；下载/投屏成功不误启动本机播放。电视控制器只取实际 CastState。
- 弹层模态限制背景键盘焦点，关闭回到原触发点；若触发点因数据变化移除，回到“全部选集”或播放器选集入口。读屏分别朗读“播放第N集”“第N集更多”，当前/上次观看语义清楚。

## App 文件接线清单（未来实施）

| 文件 / 符号 | 改动 |
| --- | --- |
| `pages/widgets/EpisodePicker.kt`、`EpisodePickerSupport.kt` | 先复用范围与身份逻辑，再抽共享展示和浏览状态；旧入口兼容转发；Lazy布局与stable keys |
| `pages/detail/ui/DetailOverview.kt` | 稳定结构的紧凑续播按钮，删除动态进度独立行 |
| `pages/detail/ui/DetailPlaybackSection.kt`、`DetailContent.kt` | 三行预览、每项更多、全集入口；主体沿用一步播放；移除详情切源和V1.2工具区 |
| `pages/detail/DetailContract.kt`、`DetailViewModel.kt` | 由既有历史恢复链映射真实目标/位置/completed；当前只有hasPlaybackHistory不足，按实际实现补展示状态，不加Room字段 |
| `pages/player/ui/PlayerSheet.kt`、`PlayerContent.kt` | 复用同一内容；按窗口方向装入底部/侧边外壳；直接选集入口，保留设置入口和既有选源 |
| `pages/player/core/PlayerContract.kt` 与下载/投屏调用方 | 复用既有Intent；核实任意目标下载/投屏入口，必要时传目标，不能先切当前播放集来完成下载 |
| `domain/model/Video.kt`、`WatchHistoryItem.kt` | 只读使用过滤后的HLS、原index、positionMs、completed；不重写解析和完成判定 |

## 完成标准与 HTML 边界

验收单集、6集、100集续看50、已完成50、末集完成、无历史、长名、稀疏index、零源；两处点集一步播放、更多操作目标正确且不改历史/电视；100集打开可见50、翻末尾关闭再开仍在末尾；新播放目标定位、焦点恢复、360/412/768与1/1.3/2字号、短横屏均可达。

HTML仅模拟数据与原型回调，不证明真实 ExoPlayer、下载、投屏、TalkBack 或 Android Lazy滚动通过。真实设备验证前先 `adb devices`，无device不自行启动模拟器。禁止因这份交接修改Android，须等用户明确要求实施。
