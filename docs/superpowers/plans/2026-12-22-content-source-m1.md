# 独立内容源 SDK M1 实施计划

> **执行状态：旧版顺序已被后续讨论替代，暂不可执行。** 当前顺序改为 [M0：真实 JS 技术与更新验证](../specs/2026-12-22-js-runtime-m0-validation-design.md) → 最小 SDK + Fake Provider 页面闭环 → 当前 CMS/正式聚合 → JS 和更新产品化。下文保留为 SDK/CMS 阶段的技术参考；须在 M0 实测后重排任务、依赖和验收，不能据旧标题跳过前置验证。

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立 api、engine、Android runtime 三模块，让当前 CMS 作为一个完整 Provider 提供统一内容能力，并在不启动 App 的情况下测试和调试。

**Architecture:** `source-api` 定义对外 gateway、Provider SPI 和标准模型；`source-engine` 注入 Provider 并实现路由、聚合与分页；`source-runtime-android` 适配当前 CMS 并提供组装工厂。现有 App 本地库和页面保持当前调用路径，平台内部字段由 adapter 封装。

**Tech Stack:** Kotlin 2.0.21、Java 17、AGP 8.12.1、Android compileSdk 36 / minSdk 24、Coroutines 1.7.3、Retrofit 2.9.0、OkHttp 4.12.0、项目现有 Gson converter、JUnit 4.13.2；新增测试依赖仅 coroutines-test、MockWebServer、okhttp-tls，与对应库同版本。okhttp-tls 仅为测试服务器创建受信任的本地证书，不关闭 TLS 校验。

**Spec:** [内容源 SDK 设计](../specs/2026-12-22-content-source-modules-design.md)。方案 B 及“当前 CMS 整体作为一个 Provider，平台字段不限制公共协议”已由用户确认；设计经只读独立检查未发现重大待决问题。本文是可审阅计划，不表示允许自动提交、安装依赖或实施产品代码。

## Global Constraints

- `source-api` 不依赖 Android、网络库、Hilt、Room 或 JS 引擎；`source-engine` 仅依赖 api 和 Coroutines。
- Java 17、Android minSdk 24、compileSdk 36；所有依赖版本由 `gradle/libs.versions.toml` 管理，不顺带升级既有依赖。
- Provider 可对应单站或已有聚合 API；不递归展开上游，不要求多个 Provider 采用相同内部 sourceKey、数字 ID 或播放字符串。
- M1 不切换生产页面、不变更 Room schema、不引入 QuickJS/Rust/UniFFI/JNA，不把 Fake/fixture 测试标成真实 JS 支持。
- 所有内容路由使用不透明 `ContentRef(providerId, id)`；原始 CMS DTO 和分隔字符串只存在 adapter 内部。
- 对外请求、结果和业务模型由我们按业务需求自定义并放在 `source-api`；SDK 不引用 App 的 Video/UiState，公共内容接口不返回平台 DTO、桥接 JSON 或要求外层自行解析的任意 extras。Provider 负责平台字段转换，App 仅在需要时映射页面模型。
- 单源预算 15 秒（含等并发槽）、聚合预算 20 秒、最大并发 4；均可注入，必须为正数。
- 最多 32 个聚合会话、空闲 10 分钟、空闲 LRU 回收；每会话最多 100 批 / 10,000 个已见内容引用。
- 同一分页位置对 NETWORK/TIMEOUT/可重试 HTTP 错误最多在下一次显式翻页重试 1 次；不自动重试限流、登录、验证、配置和解析失败。
- Kotlin `CancellationException` 继续抛出；超时只在 engine 拥有的预算边界转换，不捕获 VM `Error`。
- 只在当前分支工作，保护既有改动；未获明确提交授权时不执行 git add/commit。
- 不访问真实内容站点，不下载第三方插件，不启动模拟器；M1 验证只用 JVM、fixture 和 MockWebServer。

## Review Focus

1. A、B 两个 Provider 返回相同 id；所有详情/播放都应回到原 Provider，伪造跨 Provider 引用拒绝。
2. 全部来源成功但无内容、部分失败、全部失败是三种不同结果；不能把异常或登录页变成空数据。
3. 第 N 批某源超时后不能跳过该源数据；同 cursor 双击和父调用取消不能重复推进分页。
4. CMS 搜索结果可以只有卡片；详情中的线路名称、ID、剧集 ID 和直连 HLS 在 adapter 内转换，不泄漏字符串格式。
5. 新模块增加插件/依赖后仍不得破坏当前 App 构建；M1 成功也不能宣称完成 App 迁移或 JS 执行。

---

## 文件职责

新源码统一使用 `com.icinema.source` 包前缀；以下均为拟创建路径。

| 文件 | 职责 |
| --- | --- |
| `source-api/build.gradle.kts` | Kotlin/JVM API 模块 |
| `source-api/src/main/kotlin/com/icinema/source/api/ContentModels.kt` | 引用、卡片、分类、详情、选项、剧集、播放资源 |
| `source-api/src/main/kotlin/com/icinema/source/api/SourceResult.kt` | 结果、错误枚举和错误结构 |
| `source-api/src/main/kotlin/com/icinema/source/api/SourceRequests.kt` | 单源与聚合请求、PageToken 和 ContentPage |
| `source-api/src/main/kotlin/com/icinema/source/api/AggregateModels.kt` | 聚合条目、各源状态与 AggregatePage |
| `source-api/src/main/kotlin/com/icinema/source/api/ContentProvider.kt` | ProviderInfo、能力集合及 SPI |
| `source-api/src/main/kotlin/com/icinema/source/api/ContentGateway.kt` | 面向外层的统一 API |
| `source-engine/build.gradle.kts` | Kotlin/JVM 引擎模块 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/EngineConfig.kt` | 预算、并发、会话容量配置 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/ProviderRegistry.kt` | 注入实例注册与能力查找 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/DefaultContentGateway.kt` | 单源路由和公共 API 实现 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/SearchAggregator.kt` | 监督作用域、并发、部分结果与排序 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/SearchSessions.kt` | 聚合分页会话、重复请求、TTL/LRU 和容量 |
| `source-engine/src/main/kotlin/com/icinema/source/engine/ContentGrouping.kt` | 默认引用去重、可选精确展示分组 |
| `source-runtime-android/build.gradle.kts` | Android library、api/engine 和现有网络库 |
| `source-runtime-android/src/main/AndroidManifest.xml` | 只声明 INTERNET，不添加组件或明文流量策略 |
| `source-runtime-android/src/main/java/com/icinema/source/runtime/SourceSdk.kt` | 创建 gateway 的工厂入口 |
| `source-runtime-android/src/main/java/com/icinema/source/runtime/cms/CmsProviderConfig.kt` | Provider 身份、名称和 API baseUrl |
| `source-runtime-android/src/main/java/com/icinema/source/runtime/cms/CmsApiService.kt` | CMS Retrofit 请求与内部 DTO |
| `source-runtime-android/src/main/java/com/icinema/source/runtime/cms/CmsMapper.kt` | CMS 独有数据格式到标准模型 |
| `source-runtime-android/src/main/java/com/icinema/source/runtime/cms/CmsProvider.kt` | ContentProvider 的当前 CMS 实现 |
| `source-runtime-android/README.md` | 外层调用、单测调试方式和 M1 支持边界 |

根构建只修改 `settings.gradle.kts`、`build.gradle.kts` 和 `gradle/libs.versions.toml`。M1 在新模块内重建可复用 CMS adapter，原 App 代码暂留以保持现有调用链；重复远程实现在 M2 切换后删除，不在本次建立跨模块的临时 DTO 依赖。

## Task 1：建立三个构建模块和稳定公共契约

**Files:** 创建上述三个 build 文件、runtime manifest 和 api 下六个文件；修改根构建与版本目录。测试为 `source-api/src/test/kotlin/com/icinema/source/api/ContentContractTest.kt`。

**Interfaces:** `ContentGateway` / `ContentProvider` 方法签名按设计第 5 节。字段冻结如下，集合使用只读 List/Set；除了标注可选项外不得为 null。

下列类型均为 SDK 自定义业务模型，不是当前 App 类型的搬迁或 CMS DTO 的别名；内容模型不添加 Android、Compose、Room、Retrofit 或平台字段序列化注解。公开 JSON schema 仅在 M3 的桥边界定义，不让外层为读取业务数据解析 JSON。

| 类型 | 字段/签名 |
| --- | --- |
| `ContentRef` / `CategoryRef` | `providerId: String, id: String`，二者非空白，构造时 require |
| `ProviderInfo` | `id: String, name: String, version: String, capabilities: Set<SourceCapability>` |
| `SourceCapability` | `CATEGORIES, BROWSE, SEARCH, DETAIL, RESOLVE` |
| `ContentCard` | `ref: ContentRef, title: String, posterUrl: String? = null, year: String? = null, kind: String? = null` |
| `ContentCategory` | `ref: CategoryRef, name: String, parent: CategoryRef? = null` |
| `ContentDetail` | `card: ContentCard, summary: String?, actors: List<String>, directors: List<String>, area: String?, options: List<PlaybackOption>` |
| `PlaybackOption` | `id: String, name: String, episodes: List<Episode>` |
| `Episode` | `id: String, title: String, order: Int`，顺序从 0 开始 |
| `PlaybackResource` | `url: String, mediaType: MediaType, expiresAtEpochMs: Long? = null`；`MediaType` 首期仅 `HLS` |
| `PageToken` | `Number(value: Int)`（require ≥1）或 `Cursor(value: String)`（require 非空白） |
| `ContentPage<T>` | `items: List<T>, next: PageToken?` |
| `SearchRequest` | `providerId: String, keyword: String, page: PageToken? = null` |
| `BrowseRequest` | `providerId: String, category: CategoryRef? = null, page: PageToken? = null` |
| `PlaybackRequest` | `content: ContentRef, optionId: String, episodeId: String` |
| `AggregateSearchRequest` | `keyword: String, providerIds: Set<String>? = null, cursor: String? = null` |
| `SourceResult<T>` | `Success<T>(value: T)` 或 `Failure(error: SourceError)` |
| `SourceError` | `code: SourceErrorCode, providerId: String? = null, messageKey: String? = null, httpStatus: Int? = null, retryCursor: String? = null, causes: List<SourceError> = emptyList()`；retryCursor 仅供聚合显式重试，causes 仅供聚合摘要，不递归复制网页错误 |
| `SourceErrorCode` | 设计第 5、7 节列出的单源及聚合错误码，合计包含 `HTTP / ALL_SOURCES_FAILED / CURSOR_EXPIRED / LIMIT / INTERNAL` |
| `AggregatedItem` | `groupId: String, representative: ContentCard, alternatives: List<ContentCard>`；关闭跨源分组时每项只有一个 ref |
| `SourceStatus` | `providerId: String, state: SourceState, error: SourceError? = null, exhausted: Boolean`；`SourceState = SUCCESS / FAILED / SKIPPED` |
| `AggregatePage` | `items: List<AggregatedItem>, hasNext: Boolean, cursor: String?, sourceStatuses: List<SourceStatus>` |

`ContentProvider` 可选方法默认返回带本 Provider ID 的 `UNSUPPORTED`，不强制所有平台实现全部能力。请求关键词等输入由 gateway 返回 CONFIG，不用任意异常作为对外错误。

- [ ] Step 1：先增加上述测试，验证跨 Provider 的相同 id 不等价、含 `/` 的不透明字符串 ID 原样保留、空引用被拒绝、Number(0) 被拒绝、未实现能力返回 UNSUPPORTED。
- [ ] Step 2：声明模块与插件/测试依赖。新增 kotlin-jvm（2.0.21）和 android-library（8.12.1）插件别名；api/engine 使用 `kotlin("jvm")` 对应别名、toolchain 17，runtime 使用 Android library + Kotlin Android，namespace `com.icinema.source.runtime`、compileSdk 36、minSdk 24、Java 17。三个模块不应用 Hilt/KSP/Compose。
- [ ] Step 3：运行 `./gradlew :source-api:test --tests '*ContentContractTest'`；此时因类型/契约缺失失败，而不是 Gradle 配置失败。
- [ ] Step 4：实现 api 类型和契约；runtime 暂无生产 adapter。engine 的 `api(project(":source-api"))` 暴露 API 类型；runtime 的 `api(project(":source-api"))` 和 `implementation(project(":source-engine"))` 保持构建方向。
- [ ] Step 5：重跑该测试并运行 `./gradlew :source-engine:compileKotlin :source-runtime-android:compileDebugKotlin`，确认模块独立可编译。

## Task 2：实现单源路由和有预算的聚合执行器

**Files:** 创建 engine 的 Config、Registry、Gateway、Aggregator；测试 `source-engine/src/test/kotlin/com/icinema/source/engine/ContentGatewayTest.kt`、`SearchAggregatorTest.kt`；Fake Provider 放同目录测试源码，不作为生产 Provider。

**Consumes:** Task 1 API。

**Produces:** `DefaultContentGateway(providers: List<ContentProvider>, config: EngineConfig = EngineConfig(), nowMillis: () -> Long = { System.nanoTime() / 1_000_000 }, newCursorId: () -> String = { UUID.randomUUID().toString() }) : ContentGateway`。配置字段为 `maxConcurrentCalls=4, sourceTimeoutMs=15_000L, aggregateTimeoutMs=20_000L, maxSessions=32, sessionIdleTtlMs=600_000L, maxBatchesPerSession=100, maxSeenRefsPerSession=10_000, groupMatchingTitles=false`。

- [ ] Step 1：测试单源 routing：未知 Provider 返回 CONFIG；不支持能力返回 UNSUPPORTED；分类/内容归属不匹配拒绝；合法字符串 ID 和 optionId/episodeId 原样转交。断言 Provider 返回另一个 Provider 的卡片被拒绝为 PARSE。
- [ ] Step 2：用 `runTest` 和可挂起 Fake Provider 验证聚合：A 成功 B 失败保留 A；全部成功空列表是成功；全部失败携带原因；异常 Exception 转 INTERNAL；父协程取消所有子调用且不返回普通结果。使用计数器/CompletableDeferred 验证活跃调用不超过 4；不要依赖真实 sleep。
- [ ] Step 3：运行 `./gradlew :source-engine:test --tests '*ContentGatewayTest' --tests '*SearchAggregatorTest'`，确认新增行为失败。
- [ ] Step 4：实现 registry、能力/引用校验、单源预算、监督聚合和稳定轮询排序。使用 coroutine Semaphore，单源预算包围等待槽位和调用整体；单源异常归类不吞外层取消。整体超时后保留调用局部已完成状态，其余标 TIMEOUT。
- [ ] Step 5：增加虚拟时间断言：单源 15 秒退出，等待槽位算预算，20 秒整体预算保留已完成结果，父调用在截止前取消时继续抛 CancellationException。错误消息不得复制异常正文。
- [ ] Step 6：重跑以上两个测试。分页调用暂在 Task 3 完成，不将未实现的 cursor 静默当首批重新查询。

## Task 3：实现独立来源分页、会话和去重

**Files:** 创建 SearchSessions、ContentGrouping，接入 DefaultContentGateway / SearchAggregator。测试 `SearchSessionsTest.kt`、`ContentGroupingTest.kt`（与 Task 2 相同测试目录）。

**Consumes:** Task 2 executor、注入时钟和 ID 生成器。

**Produces:** `aggregateSearch(request): SourceResult<AggregatePage>` 完整行为；单源 token 与 engine cursor 分离。

- [ ] Step 1：写测试：A 返回页码 next、B 返回 cursor next，翻页时分别传回各自 token；结束的源不再请求；B 超时不推进且下批只重试该位置一次；全源失败仍有重试机会时 Failure.error.retryCursor 可继续，同一个位置第二次失败不再生成重试 cursor；RATE_LIMITED 不进入自动重试循环；每批包含每源所有条目。
- [ ] Step 2：写测试：重复/并发同 cursor 使用同一已发布成功或失败响应；同会话后继 cursor 重新请求前驱仍返回前驱结果；父调用取消不发布本批 token；等会话锁计入 20 秒整体预算且未取锁超时不改会话；关键词/来源集合不匹配返回 CONFIG；来源版本变化或 cursor 不存在返回 CURSOR_EXPIRED。
- [ ] Step 3：写容量测试：32 个会话后淘汰最久空闲者；活跃会话不得被淘汰，无可回收槽时返回 LIMIT；空闲达到 600_000ms 失效；达到 100 批或 10,000 已见 ref 后结束并标记 LIMIT。时钟使用 TestCoroutineScheduler 的 currentTime，cursor ID 使用确定性序列。
- [ ] Step 4：写分组测试：默认仅同 ref 去重；开启时“标准化标题+完整年份+类型”一致才分组，缺字段或年份不同不合并；保留所有来源；跨批新增来源作为该组增量返回，不冒充可直接跨源播放的详情。
- [ ] Step 5：运行 `./gradlew :source-engine:test --tests '*SearchSessionsTest' --tests '*ContentGroupingTest'` 确认行为未实现。
- [ ] Step 6：实现会话存储与每会话锁，先收集本批结果，正常完成后一次发布状态和可重读响应。将“初次查询及后继查询”的响应都计入批次数，cursor 缓存在同一有界会话内，不另建无限全局 map。随机 token 不暴露站内 next 或身份信息。
- [ ] Step 7：实现去重；标题规范化仅 Unicode NFKC、trim、合并空白、Locale.ROOT 小写，不删除“导演剪辑版”等有效词。完整年份为四位数字；类型非空且完全一致才可分组。展示 groupId 会话内稳定，持久化仍用 ContentRef。
- [ ] Step 8：运行 `./gradlew :source-engine:test`，确认 Task 2 的取消、预算和错误隔离仍通过。

## Task 4：封装当前 CMS 的完整远程能力

**Files:** 创建 runtime 的 cms 包下四个文件。测试为 `source-runtime-android/src/test/java/com/icinema/source/runtime/cms/CmsProviderTest.kt`、`CmsMapperTest.kt`；fixture 放 `source-runtime-android/src/test/resources/cms/{categories,search,detail,business-error,malformed}.json`。

**Consumes:** `ContentProvider` 契约，不依赖 engine 内部实现或 App DTO。

**Produces:** `CmsProviderConfig(id: String, name: String, baseUrl: String)`；模块内部 `CmsProvider(config: CmsProviderConfig, api: CmsApiService) : ContentProvider`。公开创建由 Task 5 工厂提供。

- [ ] Step 1：依据当前 CmsApiService 写 MockWebServer 测试：分类为 `api.php/provide/vod/?ac=list&t=0`；浏览/搜索/详情为同一路径的 `ac=detail`，分别验证 `t / wd / ids / pg`；保持当前默认 `limit=5`。断言中文/空格/& 等关键词由 Retrofit 编码而不是字符串拼接。
- [ ] Step 2：写映射测试：`code != 1` 返回错误；200 HTML、非法 JSON、缺失 list、非法卡片返回 PARSE；合法空 list 是成功；`class` 和 `list` 两种分类结果可用。401→LOGIN_REQUIRED，403→BLOCKED，404→NOT_FOUND，429→RATE_LIMITED，其他非 2xx→HTTP；I/O 错误为 NETWORK；不凭普通 403 自动断言浏览器挑战。
- [ ] Step 3：写详情测试：CMS `$$$ / # / $` 字符串转换为播放选项与剧集，允许 URL 内含 `$`（分隔 limit=2）；可缺失播放线路；`resolve` 校验内容/选项/剧集归属，输出 HTTP/HTTPS 直连 .m3u8 及显式 HLS 类型，普通播放器网页返回 UNSUPPORTED，不做嗅探。Native 当前资源支持不代表 JS 获得明文 HTTP 权限。
- [ ] Step 4：写分页/取消测试：有 pagecount 时准确返回 next；缺字段且非空时继续、空时结束；Cursor token 对当前仅页码 CMS 返回 CONFIG；Number(2) 不变成重复首批；Retrofit suspend 请求取消后底层 Call 终止，可用 OkHttp EventListener/服务器挂起响应观察，不靠长 sleep。
- [ ] Step 5：运行 `./gradlew :source-runtime-android:testDebugUnitTest --tests '*CmsProviderTest' --tests '*CmsMapperTest'` 确认行为失败。
- [ ] Step 6：实现内部 DTO、请求、mapper 和 adapter。细节参考当前 `app/.../CmsApiService.kt`、`CmsModels.kt`、`ApiResponse.kt` 和 `domain/model/Video.kt`，不直接引用这些 App 包。列表生成轻量卡片，详情生成选项；`resolve` 重新获取并验证详情后返回资源，避免跨调用共享可变“当前片目”。
- [ ] Step 7：错误正文和异常文本不向外复制；CMS msg 在确认安全且有模板映射前只用于内部分类，不成为任意 UI 文案。年份/类型保持保守映射，不做跨站推测。
- [ ] Step 8：重跑该模块单元测试，确认纯网络/映射测试不触及 Android Context、SharedPreferences 或 Log。

## Task 5：SDK 工厂、完整契约调用与独立调试说明

**Files:** 创建 `SourceSdk.kt`、runtime README；测试 `source-runtime-android/src/test/java/com/icinema/source/runtime/SourceSdkContractTest.kt`。

**Consumes:** Task 2/3 `DefaultContentGateway` 和 Task 4 `CmsProvider`。

**Produces:** `SourceSdk.create(cmsProviders: List<CmsProviderConfig>, additionalProviders: List<ContentProvider> = emptyList(), engineConfig: EngineConfig = EngineConfig(), httpClient: OkHttpClient = defaultHttpClient()): ContentGateway`。这是 Android runtime 的组装入口，可注入 App 现有或测试 HTTP 客户端，纯 source-api 不暴露 OkHttp 类型；runtime 以 `api(libs.okhttp.core)` 导出其公开工厂参数所需依赖。默认客户端供所有 Native CMS Provider 共享，连接/读/写超时 30 秒，调用受 engine 预算和 Retrofit 取消约束，不安装自由正文日志拦截器。M1 不持久化账号/Cookie，不宣称已有会话隔离。

- [ ] Step 1：写 SDK 级契约测试：配置两个不同 Provider ID 的 MockWebServer CMS，让两者均返回 id=1；从公共 API 执行 `providers → categories → browse/search → detail → resolve`，核对所有请求都到正确服务器。业务测试不依赖任何 App 类。
- [ ] Step 2：测试通过 `additionalProviders` 注入两个具有不同内部数据格式的 Fake Provider，其中一个 fixture 使用 `vod_name/vod_pic`，另一个使用 `name/cover`，分别在 Provider 内映射。用只依赖 source-api 的消费测试函数读取相同的 `ContentCard.title/posterUrl`，不按 Provider 分支取字段、不解析原始 JSON、不引用 App 模型，证明不需要 CMS 的 sourceKey/playFrom/playUrl；聚合时保留内容引用、能力与每源错误。重复 Provider ID 在组装时被拒绝。
- [ ] Step 3：运行 `./gradlew :source-runtime-android:testDebugUnitTest --tests '*SourceSdkContractTest'` 观察缺失工厂导致的失败。
- [ ] Step 4：实现工厂。配置校验 HTTPS API baseUrl、非空 ID/名称；SDK 工厂端到端测试用 HTTPS MockWebServer + okhttp-tls 创建测试证书，注入仅信任该证书的客户端；不对公开 API 添加“关闭 TLS 校验”开关。Task 4 的内部 adapter 单测可以使用 HTTP loopback，不经生产配置入口。工厂不读取全局 Context、不自动访问远端；请求发生在 suspend API 调用时。
- [ ] Step 5：补充 gateway 级测试验证 TLS/URL 配置错误、列表缺内容和真实解析失败没有被隐藏。无需新增 App 调试页面或外部测试服务器。
- [ ] Step 6：README 写出最小调用片段、能力检查、完整结果分支及断点位置：公开 gateway、CmsProvider、mapper；列明单元测试 Run/Debug 与命令，不把 Android library 描述成可直接启动应用。注明 M1 无 JS/浏览器/热更新，真实 QuickJS 需 Android ABI 或另行构建桌面引擎。
- [ ] Step 7：执行 `./gradlew :source-api:test :source-engine:test :source-runtime-android:testDebugUnitTest :source-runtime-android:assembleDebug :app:compileDebugKotlin`。这些是实施完成后的验收命令，本轮只编写计划，未执行。
- [ ] Step 8：执行 `git diff --check` 并审阅最终 diff；确认未变更 App 业务代码、Room schema、当前站点配置、播放器和用户文件。只有以上测试实际通过，才报告 M1 完成；失败记录命令和最小阻塞，不擅自安装环境或启动设备。

## 自检与后续边界

设计要求已分配：公开协议→Task 1；能力/路由/并发/错误/取消→Task 2；分页/会话/分组→Task 3；当前 CMS 全远程适配→Task 4；统一调用、独立调试和原 App 构建回归→Task 5。五项 Review Focus 均有对应测试。

M2 的生产接入和旧数据兼容、M3 的真实 JS 引擎与插件工具链、M4 的安装/验证不属于本计划。它们各自完成设计和验收，不能因统一接口存在就提前宣布实现。当前 CMS 模拟登录和 App 收藏/历史/下载始终不属于 Provider 的通用远程契约。

推荐后续由当前会话按 `executing-plans` 顺序实施：五个任务依赖同一套接口，顺序实现更易保持一致；本次独立审阅针对设计，不替代实现后的代码审查。本轮未实施、未提交。
