# JS 内容源 runtime

当前 App 已通过此模块请求现有 CMS；旧 Retrofit CMS DTO/API 不再参与远程链路。

```text
App Repository → source-api.ContentGateway
    → QuickJS：cms.js request(operation,args)
    → Kotlin suspend / OkHttp：原始 HTTPS 正文
    → 同一个 QuickJS 实例：cms.js parse(operation,args,body)
    → 严格模型校验 → source-api 自定义类型 → App 页面模型
```

`source-api` 是纯 Kotlin/JVM 模块，定义分类、卡片、详情、选项、剧集、HLS 资源、分页和结构化错误。它不依赖 Android、App、OkHttp、JS 引擎或 CMS 字段。

## 选型备注（2026-12-22）

最初希望探索 **Rust + FFI + QuickJS** 路线；本轮实测发现 **Zipline 底层 QuickJS 已能满足当前需求**，是一次意外收获，因此先采用这一更直接的执行后端，Rust/FFI 保留为可选方向。另将**单独学习 Zipline 完整模式**记为学习方向；当前只用了底层引擎，不等于已接入完整 Zipline 服务/插件体系，也不据此自动追加迁移工作。详见[架构选型记录](../docs/superpowers/specs/2026-12-22-content-source-modules-design.md)。

## 调用

```kotlin
val gateway: ContentGateway = CmsSource.create(
    providerId = "legacy-cms",
    baseUrl = "https://api.dyttcj.com/",
    httpClient = client
)
val page = gateway.search("关键词", PageToken.Number(1)).getOrThrow()
val detail = gateway.detail(page.items.first().ref).getOrThrow()
val option = detail.options.first { p -> p.episodes.any { it.resource != null } }
val episode = option.episodes.first { it.resource != null }
val resource = gateway.resolve(
    PlaybackRequest(detail.card.ref, option.id, episode.id)
).getOrThrow()
```

生产调用应分别处理 `SourceResult.Success` 和 `SourceResult.Failure`；`getOrThrow()` 便于仓库已有 `Result` 边界转换。父协程取消继续抛出，不转换为空数据或错误页成功。`next=null` 明确表示结束；CMS 不支持 cursor 时返回 `UNSUPPORTED`。App 本轮仍兼容原有页码式端口；外层不应靠短页推断 SDK 分页结束。

## JS 协议与边界

自有插件位于 `src/main/resources/plugins/cms.js`，作为 JAR resource 打包，不依赖 Activity/assets 管理器。宿主提供调用参数，插件生成相对路径及字符串 query；所有站点字段、业务响应码、分页和 `$$$ / # / $` 解析都在 JS 内完成。Kotlin 只解码统一业务结果。

协议 `apiVersion=1` 的 `plugin` 提供与登记 ID 一致的 `key`（CMS 为 `'cms'`）、`version`、`request`、`parse`；当前操作为 `categories/browse/search/detail/resolve`。这是本项目的内容适配器协议，不声称兼容其他生态相同版本号。

当前后端是 Apache-2.0 的 `app.cash.zipline:zipline:1.17.0` 低层 QuickJS API，兼容项目 Kotlin 2.0.21。没有采用 Zipline 的 Kotlin/JS 服务插件格式。此版本低层 API 没有可用的 Promise job pump，因此显式拒绝 Promise 返回值，不把同步桥包装成 `async` 冒充已实现异步；网络由宿主 suspend 调度，UI 不阻塞。

- 每调用一个独立 Runtime、owner 线程；默认最多4个活跃调用。
- 默认整调用15秒（含等并发槽），JS heap16MiB、stack256KiB、脚本256KiB、正文/标准结果4MiB。
- JS 有同步执行中断；HTTP 跟随协程取消。每次关闭 Runtime，不保留跨调用 JS 全局状态。
- 请求限配置的 HTTPS origin，不跟随重定向，不共享 Cookie 或 HTTP cache，不绑定文件、Java 反射、进程和任意远程 import。
- 直连 HTTP(S) HLS 为当前播放器支持范围。网页播放器地址保留为无直连资源的剧集，resolve 返回 `UNSUPPORTED`；App 只展示可播直连剧集，保留原剧集下标及线路名以兼容历史/下载。
- 独立 Runtime 不是进程沙箱，不承诺能隔离引擎 native crash；当前仅执行可信自有脚本。

## SDK 独立插件更新

公开发布库：[wayforge/icinema-plugins](https://github.com/wayforge/icinema-plugins)。JS 的维护、版本和发布在该库；Android SDK 独立负责检查、下载、验证、安装和加载。无需后台、GitHub token 或 App 数据表。

```kotlin
val plugins = PluginManager(
    directory = privateDirectory,
    manifestUrl = "https://raw.githubusercontent.com/wayforge/icinema-plugins/main/manifest.json",
    definitions = listOf(PluginDefinition("cms", CmsSource.bundledScript())),
    httpClient = client
)
val gateway: ContentGateway = plugins.gateway("legacy-cms", "cms", "https://api.dyttcj.com/")
val result = plugins.refreshPlugins() // suspend；可先使用 gateway 的本地版本，不阻塞 UI
val versions = plugins.installedVersions()
```

- `PluginDefinition.id` 是脚本身份，`providerId` 是内容源实例身份，文件名和展示名可独立变化；同一脚本可组装不同 Provider 实例。
- 清单支持多个独立命名 JS，只下载本地明确登记的 ID，不自动执行未知脚本。App 当前只登记 cms，diagnostics/update-probe 仅供测试。
- 清单 schemaVersion=1，条目含 id/name/version/apiVersion/url/sha256；版本严格为数字 x.y.z。低版本拒绝，同版本正文摘要不符拒绝，不重复下载安装。
- 清单来自配置的 HTTPS 仓库，JS URL 必须为同 origin、同 owner/repo 且固定40位 commit。禁止重定向、Cookie、HTTP缓存及继承 App 拦截器/认证器；清单限128KiB/64条、脚本限256KiB、每HTTP调用限15秒。
- 下载按原始字节校验 SHA-256、严格 UTF-8，再用真实 QuickJS 检查目标 key/version/apiVersion 与入口。更新先暂存和 fsync，提交前检查取消，再原子 rename。脚本、内嵌版本及摘要在同一个记录中提交。
- 每个插件独立文件；刷新串行，单个失败继续其余插件。返回 UPDATED/CURRENT/NOT_LISTED/REJECTED/FAILED，清单整体失败用 manifestFailed 标记；父取消继续抛出。
- 在途内容调用使用启动时源码快照，新调用执行新版本；重建 manager 从持久记录恢复。损坏记录/未提交候选不阻止内置版兜底。目录只能由一个 manager/进程管理。
- App Application 用进程级 SupervisorJob+IO 启动一次后台刷新，日志只含 ID/版本/状态，不刷新页面、不清历史或缓存。离线/远端不可用时继续本地或内置版。

**信任边界：** 本轮信任固定 HTTPS 仓库及其维护者。SHA-256 仅校验完整性，不是独立发布者认证；尚无签名发布、密钥轮换或仓库被接管保护。只使用自有可信脚本。语法/协议合法但业务有误不会自动回滚，需发布更高版本修复；不支持版本降级或任意插件市场。

发布按公开库 README：先提交推送各 JS，再用 `node tools/release.mjs wayforge/icinema-plugins <commit>` 生成清单并推送。APK 的内置资源为已审阅固定快照，构建不在线下载；本轮内置cms1.0.0，远端先发布1.0.1，再发布1.0.2（请求 limit 从5改6，诊断返回值同步变化），用于验证同一APK更新规则。以后同步内置版时，从已审核发布commit复制cms.js并跑测试。

## 低层可信本地安装

```kotlin
val store = PluginStore(privateDirectory, CmsSource.bundledScript())
val gateway = CmsSource.create("legacy-cms", baseUrl, client, store::read)
store.install(trustedUpdatedScript)
```

安装先用无原生能力的新 Runtime 校验脚本和注册协议，再写暂存文件、fsync、同目录 rename 切换 active.js。调用启动时读取一个源码快照，因此正在执行的调用继续旧版，后续调用用新版；不复用旧暖实例。未提交候选不参与启动，非法语法/不兼容协议不会覆盖旧版。

暂存完成后检查取消，再以单次 rename 为提交点。提交前取消会丢弃候选、保留旧版；提交后不回滚，取消不再表示安装未发生。一个目录由同一个 `PluginStore` 实例管理，实例内串行安装，不支持多进程并发写同一目录。

这是**可信本地源码的低层替换机制**；版本防降级、发布目录和摘要校验属于上面的 PluginManager，不应绕过 manager 直接写其目录。单独使用 PluginStore 不承诺远程发布信任、版本策略或业务健康检查。未添加更新 UI、定时后台轮询、任意插件 init 状态迁移。若插件需要新增 Host 能力，仍需更新 APK。App 已改用 manager 的独立目录 `content-plugin-updates`，不迁移旧实验 active.js；旧实验文件保留、不删除，当前正式基线使用内置版和新记录。

## 独立测试和断点

要求本机 JDK17；可通过 JAVA_HOME 指向已安装的JDK，不需要升级项目工具链。

```sh
./gradlew :source-api:test :source-runtime-android:testDebugUnitTest
adb devices
./gradlew :source-runtime-android:connectedDebugAndroidTest
./gradlew test :app:assembleDebug :source-runtime-android:lintDebug :app:lintDebug
```

本地单测通过 Gradle runtime substitution 使用同版桌面 JNI；`src/sharedTest` 的同一组测试在 Android 上使用设备 ABI 的 JNI，不能用前者代替后者。HTTPS fixture 使用仅信任测试证书的客户端，没有关闭证书校验。无需调试 App 或页面，可在测试方法、JsContentGateway、JsExecutor、SourceJson 设置 Kotlin 断点；当前未提供 JS 远程调试器。

真实站点冒烟默认跳过，显式执行：

```sh
./gradlew :source-runtime-android:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.liveCms=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.icinema.source.runtime.LiveCmsSmokeTest
```

真实公开库的匿名下载、双插件新版规则执行与重开恢复，显式执行：

```sh
adb devices
./gradlew :source-runtime-android:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.livePlugins=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.icinema.source.runtime.LivePluginUpdateTest
```

`src/sharedTest/.../PluginUpdateTest.kt` 在 JVM 和设备运行相同的 HTTPS+真实引擎验证，不依赖 App；远端真站/live 下载默认跳过，不作为离线CI前提。

2026-12-22 上一阶段已在 arm64/API36 真机运行受控测试和真实 CMS 分类→浏览→搜索→详情→resolve，14/14通过；搜索→详情→播放→返回Maestro入口49秒通过，截图确认实际视频画面、播放时间00:04 / 42:56及无加载指示（不只断言暂停按钮）。本轮更新机制的最新验证见[执行记录](../docs/superpowers/plans/2026-12-22-plugin-updates.md)。四个打包 ABI 的 QuickJS ELF LOAD 对齐均为16384；未运行16KiB页设备、其他ABI或最低API24。DOM/浏览器能力、Cookie登录、完整异步插件和正式多源调度不属于当前完成声明。

本轮更新验收：JVM runtime Debug/Release各25项、真机完整27项零失败；最终live确认CMS和update-probe均从公开库下载并执行1.0.2、重建恢复。App同一APK从CMS1.0.1/limit5更新到1.0.2/limit6，安装时间与APK摘要保持不变；新版真实搜索→详情→播放→返回48秒通过，截图00:12 / 42:56。GitHub Raw曾在缓存期返回旧清单，随后正常更新，不能承诺即时发布。全仓test/assembleDebug/lint命令exit0；App既有PlayerContent.kt:44 lint error仍存在，runtime lint无问题。
