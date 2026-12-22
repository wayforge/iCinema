# JS CMS 接入实施计划

> 使用 executing-plans 顺序实施，TDD；用户已授权实施至独立模块与 App 链路可交互。当前分支工作，不提交/推送，不删除旧用户数据。

**Goal:** source-api 自定义协议 → 真实 QuickJS CMS 插件 → 原生 HTTP → App 页面及播放数据。
**Architecture:** `source-api` 纯 JVM；`source-runtime-android` 提供单 Provider gateway、受限 JS 执行、HTTP 和本地脚本更新；App 只保留本地业务与现有页面模型适配。此次不建复杂 source-engine。
**Spec:** 本轮用户批准的收敛范围优先于旧 M0/M1 分期；参见 `../specs/2026-12-22-content-source-modules-design.md`。

## Global Constraints
- Java 17 / Kotlin 2.0.21 / minSdk 24；保护旧收藏、历史、下载、缓存与线路标识。
- 平台字段只在 JS 内处理；网络返回原始正文，不经过旧 Gson DTO。公共 API 不依赖 App、Android 或网络库。
- 先独立真实引擎和受控 HTTP 测试通过，再替换 App。仅打包自有可信 CMS 插件；无任意远程插件执行/市场。
- 本轮 CMS 使用显式 `request(operation,args)` / `parse(operation,args,body)` 协议，Kotlin suspend 执行网络；选型以中断/限额和现有工具链兼容优先，不承诺浏览器 DOM 或完整 async Host API。Promise 若后端无法调度则明确拒绝，不静默返回空结果；后续扩展不改变 source-api。
- 每次调用独立引擎、有限并发、来源 HTTPS 同源网络请求、禁重定向、正文和脚本大小上限、调用 deadline 和父取消。
- Android 测试先 adb devices；不得启动/停止模拟器。用户已授权必要依赖获取和本地设备验证，不发布。

## Review Focus
1. 非法/缺失数据不得伪装空成功；不透明 ID、分页和跨 Provider 引用校验。
2. JS 无限循环、内存超限、HTTP 取消不能遗留后台工作。
3. 请求路径不得逃离已配置 API origin；查询编码正确；错误不泄漏响应正文。
4. 更新失败/中断不得覆盖已激活脚本，调用不混用版本。
5. App 不再解析 CMS 拼接串；旧缓存仍能读取，线路 key/episode index 和本地数据保持。

## Task 1: 公共协议与构建
Files: settings.gradle.kts、根 build.gradle.kts、版本目录、两个模块 build 文件、source-api/.../Content*.kt。
Interfaces: ContentGateway 的 categories/browse/search/detail/resolve 返回 SourceResult；ContentRef(providerId,id)、ContentPage(items,next)、ContentCard、ContentDetail、PlaybackOption/Episode/PlaybackResource 是 SDK 自定义模型。
- [x] 写 ContentContractTest，验证非法引用/分页/播放资源被拒绝且字符串 ID 保留；运行 RED。
- [x] 最小实现协议；运行 `:source-api:test` GREEN。

## Task 2: JS、HTTP 和本地版本切换
Files: source-runtime-android 下 JsContentGateway.kt、JsExecutor.kt、PluginStore.kt、SourceJson.kt、cms.js；测试 JsContentGatewayTest/PluginStoreTest；Android 共享真实链路测试。
Interfaces: JsContentGateway(providerId, baseUrl, scriptSource, httpClient, config): ContentGateway；CmsSource.create(...) 打包自有插件；PluginStore 提供当前源码及经过验证的本地 install。
- [x] 先写真引擎+MockWebServer 的分类/浏览/搜索/详情/resolve、分页、错误、编码、非法结果测试，运行 RED。
- [x] 实现 JS request/parse 和宿主 schema 校验，网络使用可取消 OkHttp；运行 GREEN。
- [x] 新增死循环、父取消、堆/栈、同源限制、超限响应及 v1→v2/坏更新/恢复测试；初版测试和审阅回归均已观察失败，修复后继续全套复验。
- [x] Android 上执行同类测试，不以 JVM 原生库替代设备 ABI 验证。

## Task 3: App 远程替换
Files: App SourceRemoteDataSource.kt、CmsRepositoryImpl.kt、ICinemaModule.kt、Video.kt、快照卡片裁剪；删除已经无调用者的旧 CMS 远程 DTO/API/mapper 函数。
Interfaces: Repository 构造接收 ContentGateway；App mapper 将 legacy-cms 的不透明数字引用转换到现有领域模型，结构化播放线路直接供页面/播放器使用，不重新拼接 CMS 格式。
- [x] 先写 mapper/远程适配测试，覆盖字段、线路/index、非法数字、未知来源；RED。
- [x] 替换远程四方法及推荐调用，保留本地业务；GREEN。
- [x] 运行全仓 test、assembleDebug、模块 Android 测试、lint；安装 App 并进行设备可交互冒烟，若站点不可用明确报告，不以缓存宣称真实请求成功。

## Task 4: 交付复核
- [x] 一次独立只读代码审阅，重要问题补回归测试修复。
- [x] README 记录 API、独立测试命令、实际能力/未覆盖项；更新计划和验证 ledger；检查 diff 不包含私密内容、用户数据或生成产物。

## 最终验证 ledger（2026-12-22）

所有 Gradle 命令使用临时 JDK17 的 JAVA_HOME；设备 SM-A175F / Android16（API36）/ arm64，未启动模拟器。

| 验证 | 结果与证据 |
| --- | --- |
| `./gradlew test :app:assembleDebug :source-runtime-android:lintDebug :app:lintDebug` | exit 0；source-api 2项，runtime Debug/Release各13项，App Debug/Release各172项，全部零失败。日志 `icinema-final-suite.log`；各模块 build/test-results XML。 |
| `./gradlew :source-runtime-android:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.liveCms=true` | 最终修复后14/14通过、0跳过；包含13项受控真引擎测试和1项真实CMS冒烟。日志 `icinema-final-device.log`；模块 build/outputs/androidTest-results/connected/debug XML。 |
| `adb install -r app/build/outputs/apk/debug/app-debug.apk` | 最终APK覆盖安装成功，不清用户数据。 |
| Maestro `entries/viewing/real-playback.yaml` | 最终APK补强入口1/1通过，49秒（`icinema-ui-progress/result.xml`）：真实搜索→详情→播放→返回；截图确认实际视频画面、00:04 / 42:56、无加载指示。前后入口指纹均为 `554753862177ff19ad68ae4b13f1f1de3e492b3e7899ee31aa4bdc5334117cfd`，缓存结果已更新。旧入口只检查暂停按钮，曾把缓冲00:00误判为播放，已修正，不作为完成证据。系统息屏通过正常电源键唤醒、上滑恢复，无密码操作。 |
| 独立审阅复核 | 两项Important回归先RED再GREEN；审阅者定向复核确认已修复、无新增重要缺陷。 |
| Lint / diff | runtime无问题；App现存1 error、91 warnings、1 hint，错误为未修改的PlayerContent.kt:44；不宣称App lint全绿。`git diff --check`通过；未跟踪文件无build产物、APK、密钥或用户数据。 |

日志、Maestro截图和XML保存在会话临时目录 `…/T/opencode/`，不纳入提交。仍未验证最低API24、其他ABI运行、16KiB页设备或Release安装；仅支持可信本地脚本、同步两阶段协议，无DOM/完整Promise调度/远程插件市场。

## 执行记录
- 基线：`:app:testDebugUnitTest` 因缺 JDK17 未开始编译；正在本地临时目录准备 JDK17，不修改项目 toolchain。
- 环境已补齐：临时目录 Azul JDK17，通过 JAVA_HOME 使用；无全局 JDK/SDK 改动。
- Task 1 complete：ContentContractTest 缺类型 RED → 两项测试 GREEN。
- Task 2 进度：真实 JVM QuickJS+HTTPS 共9项测试通过（随后追加边界测试）；Android 首次发现共享测试名空格不兼容低版本 DEX，改 camelCase；测试 runner 缺依赖已明确添加，正在重跑。
- Task 3 进度：SourceRemoteDataSourceTest 缺实现 RED 已记录；完成新模型适配、仓库远程替换与 DI。旧 DTO/API 已无调用者并删除；结构化播放数据保留旧缓存回退。
- 排障：异步取消测试曾即时读取 dispatcher 计数导致竞态；改为等待 OkHttp callFailed/cancelled 的实际 I/O 终止证据，不加 sleep。
- 真实站点：macOS Python 请求分类/列表均403，不能据此宣称真实站点链路通过；后续设备端显式 liveCms 冒烟独立验证，失败如实保留。
- 设备真实站点已验证：LiveCmsSmokeTest 显式开启，1/1通过，API36 arm64设备返回32分类、20卡片、2播放选项；分类/浏览/搜索/详情/resolve全部真实经过JS。
- 独立审阅：两项Important均采纳。非法布尔/数组状态码回归先失败（意外Success），改为严格整数解析；安装取消回归先失败（应v1实为v2），拆分文件暂存与激活提交边界，在取消检查后无挂起rename；最终JVM与设备套件通过。
- 依赖清理：仓库已无Retrofit调用，移除App与runtime的Retrofit依赖，改为直接声明既有解析版本Gson2.8.5，不升级版本。
- Native打包检查：arm64/armv7/x86/x86_64的QuickJS ELF LOAD对齐均16384；未有16KiB页设备运行证据。
- Lint：runtime无问题；App命令不阻断构建，但仍报未修改的PlayerContent.kt:44 UnusedBoxWithConstraintsScope及既有/版本提示警告，不冒充零错误。
- Ruling: 按仓库约束只在当前 v2-rust 分支实施，不创建 worktree，也不提交；三份已有未跟踪设计文档保留。
- Ruling: 本次优先完整替换 API 解析，CMS 采用显式两阶段 JS 协议；不以不存在的 Promise job pump 冒充 async 支持。未来 HTML/完整异步扩展需单独验证，不阻塞此确定性的 JSON 适配链。
