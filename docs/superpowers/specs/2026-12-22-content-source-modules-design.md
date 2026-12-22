# iCinema 独立内容源 SDK 设计

日期：2026-12-22。状态：总体目标设计；首批实现按后续授权收敛到真实 JS CMS 与 App 接入，见下方覆盖说明。旧 M1 计划不得按原顺序执行。

> **后续实施范围覆盖说明：** 用户随后授权优先“source-api + 真实 JS CMS + App 远程替换”。执行依据为 [本轮接入计划](../plans/2026-12-22-js-cms-integration.md)，当前能力以 [runtime README](../../../source-runtime-android/README.md) 为准。本文的完整聚合、Host.register/Promise、更新事务及各里程碑是目标设计，不能据此推断本轮全部实现；当前不建设 source-engine，CMS 使用同步 request/parse + 宿主可取消 HTTP。

> **插件更新阶段：** 随后新增 [独立发布与更新设计](2026-12-22-plugin-updates-design.md) 和 [执行记录](../plans/2026-12-22-plugin-updates.md)。已在独立公开库维护多脚本清单，runtime 的 PluginManager 管理登记插件的下载、版本、校验和独立原子激活，App 启动后台触发。此阶段仍不增加 source-engine、聚合/切源或业务数据迁移；信任配置的 HTTPS 仓库与维护者，SHA 仅用于完整性。

## 1. 设计结论

将远程内容能力组织为一个可独立测试的 SDK：统一 API 对外，Provider 适配具体平台，多源引擎负责调度和聚合，JS runtime 承载可更新的适配逻辑。

**当前 CMS 整套远程实现是第一个 Provider。它内部的字段、播放线路、拼接格式和解析方式属于平台差异，不能反过来决定公共协议。** Provider 也可以对接一个已经聚合多个网站的后端 API，不要求一个 Provider 恰好对应一个网站。

本设计的公开能力是影视内容的分类、浏览、搜索、详情、播放资源获取；不扩张成小说、漫画等全内容类型的通用框架。

## 2. 当前代码提供的依据

| 已确认实现 | 设计影响 |
| --- | --- |
| `app/src/main/java/com/icinema/data/api/CmsApiService.kt`：分类与 `vodDetail` 请求，后者覆盖列表、搜索、详情 | 这些远程能力封装成 `CmsProvider` |
| `app/src/main/java/com/icinema/data/repository/CmsRepositoryImpl.kt`：远程请求与 Room、SharedPreferences、本地快照共存 | 提取远程适配行为，不把整个仓库搬进 SDK |
| `app/src/main/java/com/icinema/domain/model/Video.kt`：解析 CMS 的 `playFrom` / `playUrl` 分隔字符串 | CMS 字符串格式在适配器内转换，不成为标准模型 |
| `app/src/main/java/com/icinema/domain/model/PlaySource.kt`：`key` 表示当前片目的播放线路 | 当前同名字段不等于通用 Provider 身份，不强制其他平台照搬 |
| `app/src/main/java/com/icinema/pages/home/HomeBizPort.kt`、`pages/detail/DetailBizPort.kt`：页面已有业务端口 | App 可在端口后接入 SDK，分阶段替换远程调用 |
| `settings.gradle.kts`：当前只有 `:app` | 新 SDK 采用方案 B 的三个 Gradle 模块 |

代码只能证明当前客户端实现，不能据此断言 CMS 后端实际聚合了多少网站。无论其上游数量多少，对本 SDK 都可以是一个 Provider。

## 3. 边界和依赖

调用关系：

```mermaid
flowchart TD
    UI[App 页面 / ViewModel]
    Facade[App 业务端口 / 适配层]
    SDK[ContentGateway：统一内容 API]
    Engine[source-engine：路由与聚合]
    CMS[CmsProvider：当前完整远程实现]
    JS[JsProvider：宿主适配器]
    Existing[其他已有聚合 API 的 Provider]
    Plugins[多个 JS 插件 / 解析模块]
    Host[原生 HTTP / 状态存储 / 可选浏览器能力]
    Local[App 本地收藏 / 历史 / 下载 / 播放器]

    UI --> Facade
    Facade --> SDK
    Facade --> Local
    SDK --> Engine
    Engine --> CMS
    Engine --> JS
    Engine --> Existing
    JS --> Plugins
    Plugins --> Host
```

上图为拟议调用关系，不表示当前项目已经实现这些模块。编译依赖如下：

| 模块 | 依赖与职责 |
| --- | --- |
| `:source-api` | Kotlin/JVM；公开 `ContentGateway`、Provider SPI、请求、模型、结构化结果；不依赖 Android、网络库、Room、Hilt 或 JS 引擎 |
| `:source-engine` | Kotlin/JVM；依赖 `source-api`、Coroutines；实现 gateway、注册表、调度、聚合和分页状态 |
| `:source-runtime-android` | Android library；依赖 `source-api`、`source-engine`；提供 CMS、JS 等适配器及 SDK 构造入口；平台能力由此组装 |
| `:app` | 页面业务只使用公共 API；DI 组装代码引用 runtime 工厂。本地库、播放器、页面缓存策略继续属于 App |

`source-engine` 不依赖 `source-runtime-android`。runtime 创建 Provider 列表并注入 engine，避免循环依赖。SDK 不依赖 App，Hilt 仅在 App 组装依赖，SDK 内部使用构造注入。

保留 Android 当前最低版本和 Java 17 工具链，正式模块复用项目现有 Coroutines、Retrofit、Gson、OkHttp。先在独立 M0 验证工程中评估真实 JS 引擎，不为建立公共接口直接把尚未验证的 Rust 或 JS 引擎依赖引入 App。

## 4. 已选方案与替代方案

- **A：仅抽 `source-api`。** 迁移小，但聚合和 runtime 仍堆在 App 中，独立测试不足。
- **B：api + engine + Android runtime，已确认。** 先让当前 CMS 和 Fake Provider 走统一 API，再接 JS；核心可以独立验证，运行时可以替换。
- **C：立即将所有内容逻辑改写到 Rust。** 可复用跨端核心，但会同时引入 NDK/ABI、FFI 和执行引擎，当前没有足够依据承担这一步成本。

### 4.1 执行后端选型记录（2026-12-22）

- **原始意图：** 探索 Rust + FFI（UniFFI/JNA 等候选）+ QuickJS 路线，构建独立内容源执行能力。
- **意外收获：** 本轮实际验证发现，Zipline 1.17.0 暴露的底层 QuickJS API 已能满足当前可信 CMS 脚本执行、原始 JSON 解析、中断与资源限额的需求，并已完成 Android App 接入与真机播放验证，无须先自行建设 Rust/FFI 层。
- **当前采用：** 以 Zipline 底层 QuickJS 作为本轮执行后端。这是实测后找到的更直接路径，不是 Rust 路线失败，也不代表最初完整多源架构已经全部实现。Rust + FFI 保留为可选后端方向，不因最初设想而立即追加该层。
- **独立学习方向（用户确认）：** 单独学习 Zipline 的完整模式，包括 Kotlin/JS 服务接口、宿主与脚本互调、代码加载/更新及生命周期；作为与当前底层引擎用法的对照，不自动扩张本轮实现范围。
- **边界：** 当前仅使用 Zipline 的低层 QuickJS API 和自定义 `request/parse` 协议，尚未采用完整 Zipline 服务/插件体系。后续学习不等于已决定迁移；Android 网络、WebView、Keystore 等平台能力仍需宿主适配。

实际实现与验证以 [本轮接入计划](../plans/2026-12-22-js-cms-integration.md) 和 [runtime README](../../../source-runtime-android/README.md) 为准；原 [M0 技术验证草案](2026-12-22-js-runtime-m0-validation-design.md) 保留作后续能力验证参考。

## 5. 公开 API：先约定能力，平台自行适配

以下是应固定的接口形状；字段对应的平台格式由 Provider 转换。公共 Kotlin 调用使用类型化对象，JSON 仅用于 JS/FFI 边界，不让外层解析桥接 JSON。

### 对外数据模型的所有权

**模块对外的数据结构由我们按影视业务能力自定义，并由 `source-api` 拥有。平台原始结构和 App 页面状态分别留在各自边界内。** 这些公共模型是业务契约，不照搬当前 CMS DTO，也不引用 App 中现有的 `Video` 或 UiState。

| 数据结构 | 定义位置 | 转换责任 |
| --- | --- | --- |
| 平台原始 DTO、HTML、JS/FFI JSON | 各 Provider / runtime 内部 | Provider 转成 `source-api` 的统一业务模型 |
| `ContentCard`、`ContentDetail`、`PlaybackResource` 等统一模型 | `source-api` | 所有 Provider 遵循同一字段语义；engine 按需聚合 |
| 加载状态、选中项、格式化文案、页面布局所需模型 | App | App 从统一业务模型映射；可直接使用业务模型的页面无须机械复制 |

例如，CMS 的 `vod_name`、其他平台的 `name` 和 HTML 标题节点都映射为 `ContentCard.title`。新增 Provider 应通过适配完成接入；只有出现真实、通用的新业务需求时才演进公共契约，不把任意平台字段塞入公开 `extras` 或 `Map<String, Any>` 让外层自行解析。

```text
平台 DTO / HTML / JS JSON
          ↓ Provider 内部映射和校验
source-api 自定义统一业务模型
          ↓ App 按需映射
页面模型 / UiState
```

编译依赖方向是 App → `source-api`，SDK 不依赖 App。公开内容方法不得返回平台 DTO、原始 JSON 或要求外层识别 Provider 才能取字段；JS/FFI 的序列化细节在模块内部收敛。内容模型不携带 Compose、Android Context、Room Entity 或 Retrofit 注解。

### 接口形状

```kotlin
// 外层负责保存和回传，不解析 id，不把它当 URL 或数字。
data class ContentRef(val providerId: String, val id: String)
data class CategoryRef(val providerId: String, val id: String)

sealed interface PageToken {
    data class Number(val value: Int) : PageToken
    data class Cursor(val value: String) : PageToken
}

data class ContentPage<T>(
    val items: List<T>,
    val next: PageToken?
)

interface ContentGateway {
    fun providers(): List<ProviderInfo>
    suspend fun categories(providerId: String): SourceResult<List<ContentCategory>>
    suspend fun browse(request: BrowseRequest): SourceResult<ContentPage<ContentCard>>
    suspend fun search(request: SearchRequest): SourceResult<ContentPage<ContentCard>>
    suspend fun detail(ref: ContentRef): SourceResult<ContentDetail>
    suspend fun resolve(request: PlaybackRequest): SourceResult<PlaybackResource>
    suspend fun aggregateSearch(request: AggregateSearchRequest): SourceResult<AggregatePage>
}

interface ContentProvider {
    val info: ProviderInfo
    suspend fun categories(): SourceResult<List<ContentCategory>>
    suspend fun browse(request: BrowseRequest): SourceResult<ContentPage<ContentCard>>
    suspend fun search(request: SearchRequest): SourceResult<ContentPage<ContentCard>>
    suspend fun detail(ref: ContentRef): SourceResult<ContentDetail>
    suspend fun resolve(request: PlaybackRequest): SourceResult<PlaybackResource>
}
```

Provider SPI 的可选方法使用返回 `UNSUPPORTED` 的默认实现。能力集合从宿主适配器实际实现导出，JS 从已注册方法推导；调用前校验能力，不伪装为空内容。Native Provider 的能力声明和方法实现通过契约测试保持一致。M1 不宣称支持账号或筛选协议；后续增加时作为明确的新能力设计。

### 类型语义

| 类型 | 必要语义 |
| --- | --- |
| `ProviderInfo` | `id`、名称、版本、能力集合；Provider ID 标识稳定安装实例，同一适配器可配置多个不同实例 |
| `ContentRef` | Provider 身份 + Provider 内部不透明内容 ID；这是通用路由信息，不包含当前 CMS 的 `sourceKey` |
| `ContentCategory` | `ref`、名称、可选父分类引用；分类归属于来源，不默认跨站等价 |
| `ContentCard` | `ref`、标题、可选封面/年份/内容类型；列表不要求包含详情或播放地址 |
| `ContentDetail` | `card`、可选简介/演员/导演/地区、`options: List<PlaybackOption>` |
| `PlaybackOption` | Provider 生成的不透明 `id`、显示名、`episodes: List<Episode>`；表示可选线路/版本，不复用 CMS 字符串 |
| `Episode` | Provider 生成的不透明 `id`、标题、显示顺序；不要求详情阶段就提供最终媒体 URL |
| `PlaybackRequest` | `content: ContentRef`、`optionId`、`episodeId`；原样回传给对应 Provider |
| `PlaybackResource` | 经校验的 `url`、显式媒体类型、可选过期时间；首期只交付当前播放器支持的直连 HLS，不声称已有通用网页解析或凭据媒体会话 |
| `SearchRequest` | `providerId`、非空关键词、`page: PageToken?`；`null` 为首批，后续必须传回上次 `next` |
| `BrowseRequest` | `providerId`、可选 `category: CategoryRef`、`page: PageToken?`；分类 Provider 必须与目标一致 |
| `AggregateSearchRequest` | 非空关键词、可选 Provider ID 集合、可选聚合 cursor；不混用单源 `PageToken` |

分页不同时传页码和 cursor，`Number` 必须 ≥1。`next=null` 表示结束。CMS 将 `pagecount` 等字段转换为 `Number`；游标站点返回 `Cursor`。未指定总条数，因为某些来源无法提供可靠总数；UI 不得再把短页自动当作最后一页。

Provider 先把内部 ID 转换为协议对象，App 始终原样回传；不生成假 `Long`、不截断字符串、不把 URL 哈希当作无冲突业务主键。绑定来源的引用不能被其他 Provider 消费，Provider 返回伪造的外部 Provider ID 时以 `PARSE` 拒绝。

### 结果与错误

`SourceResult<T>` 为 `Success(value)` 或 `Failure(SourceError)`。`SourceError` 包含 `code`、可选 `providerId`、安全的消息键、可选 HTTP status 和聚合失败时可选的 `retryCursor`；不携带任意网页正文、Cookie 或凭据。

错误码覆盖 `NETWORK`、`TIMEOUT`、`HTTP`、`LOGIN_REQUIRED`、`CHALLENGE_REQUIRED`、`NOT_FOUND`、`BLOCKED`、`PARSE`、`UNSUPPORTED`、`CONFIG`、`RATE_LIMITED`。内部 `CancellationException` 必须继续抛出，不能转换成普通失败或空列表。单源 deadline 在 engine 自己的 `withTimeoutOrNull` 边界归类为 `TIMEOUT`；外层取消立即传播。

`ContentDetail` 可以没有播放选项，但不代表“播放验证通过”。只有 `resolve` 返回当前受支持资源，播放器接线才算完成。涉及媒体请求头、Cookie 或代理的 Provider 在支持受控媒体会话前返回 `UNSUPPORTED`，不能悄悄丢掉鉴权信息后声称可播。

## 6. 当前 CMS Provider 如何接入

迁移的是当前完整远程行为：

```text
CMS 的 URL、参数、DTO、code/msg、playFrom/playUrl
                      ↓ CmsProvider 内部转换
分类 / 内容卡片 / 详情 / 播放选项 / resolve 结果
                      ↓
                 ContentGateway
```

- `CmsApiService`、CMS DTO 和网络映射移入 runtime 的 `cms` 包，不暴露给 App 页面。
- 当前 API 地址作为 Provider 配置注入；一个 CMS 适配器可以按不同配置实例化多次，公开身份不同。
- 现有 CMS 的播放线路字段由 adapter 转成选项和剧集，现有名称仍可展示，但其他 Provider 不必采用其内部结构。
- 当前详情中已有可播放直链时，adapter 内部缓存或重新获取详情后，`resolve` 返回目标 HLS；首期遵循现有播放支持范围。
- 先读取 `pagecount` 等元数据判断后续页；字段缺失时保守地对非空响应继续翻页，空响应结束，并以测试固定该回退行为。
- 分类本身从远端获取，用户的分类隐藏/排序仍由 App 管理；本地历史、收藏、下载、模拟账号登录和推荐策略不属于 CMS 远程能力。

一个 Provider 可以对接已有聚合平台，内部的子站选择、认证和多解析器调度都可以封装。跨多个 Provider 的聚合才由外层 engine 负责。不自动递归展开已有聚合 API 的上游，也不让 Provider 回调外层聚合器形成循环。

## 7. 聚合语义

### 搜索与失败隔离

`SourceRegistry` 使用注入的 Provider 实例列表，拒绝空 ID 和重复 ID；列表为空时 `providers()` 返回空，聚合搜索返回 `CONFIG`。聚合仅调度支持搜索且启用的 Provider；显式请求未知或不支持搜索的 Provider 时返回配置/能力错误，不静默漏掉。

正式聚合阶段默认最大并发 **4**、单源调用预算 **15 秒**（含等待并发槽）、聚合整体预算 **20 秒**；由 `EngineConfig` 注入并要求正数。使用可取消的 `Semaphore` 和 `supervisorScope`，不用轮询锁或全局自建 scope。HTTP 实现同时配置请求超时并支持取消；`withTimeout` 本身不保证可打断同步原生执行，JS 接入时必须实现 interrupt 和原生 I/O 取消。

- 至少一个来源成功，即使成功列表为空，均返回 `Success(AggregatePage)`，附带每个来源的成功/错误状态。
- 所有被尝试来源均失败时，返回 `Failure(ALL_SOURCES_FAILED)`；该聚合专用错误保留各来源的结构化错误摘要。仍有允许重试的位置时同时返回不透明 `retryCursor`，用户明确重试才继续；已无可重试来源时不提供该值。
- Provider 意外抛出的普通 `Exception` 仅转为该源的安全 `INTERNAL` 错误，不捕获 VM `Error`，也不吞取消。
- 整体预算到达时取消未完成来源；已完成结果保留，剩余来源标记超时。实现用整体 `withTimeoutOrNull` 包裹监督作用域，已完成状态保留在调用局部容器，超时清理结束后组装结果。
- 返回按配置的 Provider 顺序轮流取条目，保留各源站内顺序，不按网络返回先后改变排序。首期是有限预算的一次返回；渐进 `Flow` 可以后续增加，不混入本次接口。

### 分页

每次聚合调用向各未耗尽来源取一批，返回该批所有内容，无须凑齐一个跨源固定 pageSize。聚合 cursor 为 engine 内存会话的不透明随机 ID，内部记录关键词、Provider 集合/版本、各源 `next`、错误源待重试位置和去重引用集合。最多 **32** 个会话，空闲 **10 分钟**回收，淘汰空闲 LRU；时钟和 ID 生成器可注入测试。

- 某源成功后才推进它自己的 token，失败或超时不推进。
- `hasNext=true` 表示仍有成功来源未耗尽，或存在可重试失败来源；不可重试错误的来源结束本次会话。
- 每个位置最多自动重试 **1** 次，仅适用于 NETWORK/TIMEOUT/可重试 HTTP 错误；RATE_LIMITED 暂停并保留错误供用户决定新查询，不自动形成分页重试循环。失败的重试发生在下一次显式翻页，不在一次调用里重复请求。
- 同 cursor 的重复/并发请求使用单会话互斥锁，正常完成后缓存该 cursor 的成功或失败响应以及后继 cursor，重复读取不再推进；调用方取消不发布该批部分状态。聚合整体预算包含等待会话锁；超时且尚未获得锁时返回 TIMEOUT，不改会话状态。
- 进程重启、会话过期、Provider 配置或版本变化使 cursor 失效，返回 `CURSOR_EXPIRED`，调用方重新从首批查询。
- cursor 不记录到业务日志或持久存储，不含 Cookie、凭据或签名链接。每会话最多保留 **100** 批 / **10,000** 个已见引用；达到上限的会话结束，状态标记 `LIMIT`，避免长期搜索无界增长。

`SourceStatus` 包含 Provider ID、本批调用状态、可选错误及是否耗尽。`AggregatePage` 包含聚合条目、`hasNext`、可选后继 cursor 和 `sourceStatuses`。新增聚合专用错误码为 `ALL_SOURCES_FAILED`、`CURSOR_EXPIRED`、`LIMIT`、`INTERNAL`。

### 合并展示

默认只对完全相同的 `ContentRef` 去重；跨源条目保持各自身份。标准化标题 + 年份 + 内容类型只能作为可选展示分组候选，首期默认关闭，以免同名不同版本误合并。

分组开启时，仅在年份和类型都明确且标准化标题相同的情况下分组，不做模糊匹配，不丢弃来源；分组 ID 只是查询会话内的展示 ID，不能代替内容引用持久化。后续批次出现同组条目时返回新增来源引用，由 App 按分组 ID 合并到已显示卡片。详情和播放必须由用户选定的具体 `ContentRef` 路由，不能把不同来源的剧集直接拼成一个详情。

聚合分类/首页不在首个正式聚合阶段范围：不同网站分类不一定等价。首期浏览选定来源分类，多源聚合先覆盖搜索；M1 只以 Fake Provider 验证基本来源选择和数据流。

## 8. JS 插件与原生桥

`JsProvider` 实现同一个 Provider SPI。引擎为每个安装实例创建适配器，插件内部只使用站内 ID；`providerId` 由宿主附加，插件不能通过返回参数冒充其他来源。

```js
Host.register({
  key: 'example',
  name: '示例源',
  version: '1.0.0',
  apiVersion: 2,
  minAppVersion: '1.0.0',
  domains: ['example.com'],
  async search({ keyword, page }) {
    const html = await this.http.text(buildUrl(keyword, page));
    const doc = Host.html.parse(html);
    return {
      items: parseCards(doc), // 站内 id、title 等契约字段
      next: readNextPage(doc) // null 或 { kind: 'number'|'cursor', value }
    };
  }
});
```

插件 entry 名固定为 `categories / browse / search / detail / resolve`。JS 搜索参数 `page` 对应协议中的 `PageToken`（null 或带 kind/value 的对象），由 SDK 包装，不直接把对象当数字拼 URL。方法和字段与原始文档的 `feed / chapter / cursor` 不是直接兼容；此处是影视 SDK 自有协议，`apiVersion=2` 为本文的拟议版本，不代表与外部生态同版本即互通。M3 必须一并交付 JS 类型声明/JSON schema、至少一个 fixture 插件和契约测试。

共享解析逻辑可以放 JS 内部模块中：一个网站多个解析模块，或一个聚合平台一个入口。插件安装包需包含全部本地依赖、逐项完整性校验和固定版本，不允许任意远程 import。首个 JS 试点使用单文件 bundle，避免先引入复杂模块市场。

runtime 负责 Host API、HTTP/Cookie/持久化权限、Promise jobs、定时器、取消、内存和实例生命周期。插件负责站点请求和解析。同步原生桥即便用 async 包装也不自动提供并行 HTTP。

浏览器验证属于 M4 的可选平台能力：需要验证时先返回结构化错误，App 打开验证 UI；不在 engine 中持有 Activity。WebView 并非完整隔离沙箱，其按插件会话隔离须单独验证。SDK 不承诺绕过站点验证或适配所有网站。

GitHub 上的 JS 不因使用同一语言就能直接运行。CatVod、drpy、本文 Host API 的入口、宿主函数、依赖和返回模型不同，需要独立兼容 adapter；首期不承诺直接导入 JAR、Python 或全部 TVBox 配置。

## 9. App 兼容和旧数据

**这部分只约束 App 集成，不改变 `source-api`。** M0 先在独立工程验证 JS；通过后 M1 用最小 SDK + Fake Provider 打通现有页面的调试入口，保留当前生产数据路径。M2 才接入当前 CMS 并切换生产调用，按需在业务端口后替换。

现有收藏、历史、下载、分类及快照以数字视频 ID 存储，现有 `sourceKey` 多用于播放线路。M2 将旧数据归属于固定 Provider 实例 `legacy-cms`，内容数字 ID 原样转十进制字符串；播放线路在 App adapter 中映射，不把现有字段名强加给 SDK。

Room 本地行主键可以继续为 Long，但业务内容引用、查询/唯一索引、导航参数、详情/搜索缓存键和片头片尾标记必须显式保存来源及不透明 ID。若对应现有表必须变更，使用增量 Room 迁移并更新 `app/schemas`，从当前 version 10 验证已有记录、下载文件路径和播放位置保留；禁止破坏性重建或哈希代替引用。媒体缓存仍按资源/会话策略维护，不能因为 ID 改造删除已下载文件。

来源账号/Cookie 与 App 当前模拟登录分别管理；现有模拟登录不可宣称等同站点登录。旧页面模型的转换只服务 legacy-cms，其他 Provider 在 M2 使用通用引用后才向 UI 开放，不把任意字符串 ID 强转 Long。

## 10. 独立测试与调试

Android library 可以独立执行测试并设置断点。M0 使用独立 library 模块的 JVM / Android instrumented 测试承载真实引擎和编排验证，不新建调试 App 或页面；运行载体由测试框架生成。M1 才复用现有页面的调试入口验证展示。

| 层 | 测试与调试方式 | 覆盖内容 |
| --- | --- | --- |
| `source-api` | JVM JUnit | 引用、分页对象、基础校验、错误类型 |
| `source-engine` | JVM JUnit + coroutines-test + Fake Provider | 并发上限、独立失败/全失败/成功空列表、超时与取消、排序、分页/重试/失效/重复 cursor、分组保留引用 |
| CMS adapter | runtime 本地 JUnit + MockWebServer + fixture JSON | URL/参数、CMS code/msg、分页、异常正文、详情和播放映射；不依赖 Android Context |
| JS adapter 映射 | 假执行器的契约测试 | JSON 边界、能力、入参/返回校验；不能据此声称 QuickJS 已通过验证 |
| 真 QuickJS 执行 | Android instrumented 测试；若选择 Rust，另跑 Rust 核心测试 | 死循环 interrupt、OOM、线程归属、取消传播、原生网络终止、失败实例丢弃 |
| WebView / App 接入 | 设备集成测试 | 验证回调和 Cookie、历史/收藏迁移、详情和实际播放 |

拟议模块建成后命令为 `./gradlew :source-api:test :source-engine:test :source-runtime-android:testDebugUnitTest`，不要求执行整个 App。真实插件在 JVM 上执行需要桌面平台对应的引擎构建，不能因为协议是纯 Kotlin 就假设 Android `.so` 可在 macOS JVM 使用。

真实站点只做显式启用的冒烟测试，不是稳定 CI 的前提。设备测试前执行 `adb devices`；无 `device` 时提示连接设备，不自动启动模拟器。本轮只交付设计，不运行未存在的模块或宣称测试已通过。

## 11. 里程碑和验收

| 里程碑 | 可独立验收的交付 | 明确边界 |
| --- | --- | --- |
| **M0：JS 技术可行性验证** | 独立 library 模块及测试集，真实 JS 调用/Promise、受控 HTTP、HTML/JSON 解析、标准结果、中断/限额/隔离、插件 v1→v2 切换与失败保留旧版；提交实测能力表 | 不开发调试 App，不改造现有 App；未跑设备的能力标未验证；失败先调整 runtime 或缩小能力 |
| **M1：最小 SDK + Fake 页面闭环** | 自定义业务模型、统一 gateway、两个 Fake Provider；现有页面调试路径打通分类/搜索/分页/详情/选集及空态/失败/取消 | 保留生产路径；复杂聚合会话与去重后置，不因 Fake 页面正常宣称 JS 已可用 |
| **M2：当前 CMS + 正式多源接入** | 当前 CMS 完整作为 Provider；生产页面走 gateway；通用引用贯穿本地库/导航/缓存，旧数据迁移通过；逐步加入正式聚合 | 不要求首期跨站分类统一或所有媒体协议 |
| **M3：JS 后端产品化** | 采用 M0 验证通过的后端，正式接入 JsProvider、类型/schema、插件契约、网络桥和隔离，与 Native Provider 混合聚合 | M0 试验代码不自动视为可交付产品；补齐生命周期与回归 |
| **M4：更新/验证产品化** | 在 M0 更新试验上补齐插件预览、信任校验、原子安装/恢复、会话状态、用户验证和受控媒体会话 | M0 已验证更新机制，M4 才交付完整更新体验；不承诺绕过站点限制 |

M0 原生路线优先验证可复用的现有绑定；如无法完整提供中断、内存/栈上限和正确线程生命周期，再评估 Rust rquickjs + UniFFI/JNA。不能选择不满足资源控制的绑定后只靠协程超时冒充可取消。M0 通过前不冻结后端依赖/版本或启动 App 数据迁移。

模型边界验收：使用两种不同平台字段结构的 fixture，经各自 Provider 后均返回同一套 `source-api` 类型；调用方只依赖这些类型即可读取业务字段。`source-api` 可脱离 App 编译，且不存在对 App 模型、平台 DTO、Android/Compose/Room/Retrofit 类型的依赖。App 页面转换在 M1 调试路径验证、M2 生产路径回归，不反向引入 App 依赖。

## 12. GitHub 参考和证据界限

2026-12-22 直接读取以下上游仓库页面，确认其公开定位：

- [FongMi/CatVodSpider](https://github.com/FongMi/CatVodSpider)：README 提供 Java、Python、QuickJS Spider 示例和 SDK 引用方式，适合研究插件契约。
- [FongMi/TV](https://github.com/FongMi/TV)：README 列出跨站搜索并链接 CatVodSpider，仓库有 catvod/quickjs/runtime 等目录，适合后续按需研究宿主边界；尚未完成代码审计或接入验证。

前序检索提到的 drpy、myBox、Sourin、NexHub 等只作为候选，不作为本设计已验证可复用依赖。参考实现不等于自动兼容；源码复用前再核对对应版本、许可证和实际安全能力。不会自动安装插件、下载可执行 JAR、导入源清单或访问其中的内容站点。

## 13. 设计检查记录

2026-12-22 独立只读审阅未发现阻塞 M1 的重大待决问题，已核对公共协议/平台差异、JS 兼容边界、独立测试范围和分页取消语义。编写实施计划时另补齐全源失败的显式重试 cursor 和等会话锁的整体预算归属。本记录是设计检查，不代表代码、引擎或站点功能已验证。

随后按用户讨论调整执行顺序：真实 JS 技术与插件更新验证提前到 M0，Fake 页面闭环作为 M1，原 SDK/CMS 计划只作为后续参考。前述独立审阅针对调整前版本，不代表本轮新增 M0 已通过实测或独立审阅。
