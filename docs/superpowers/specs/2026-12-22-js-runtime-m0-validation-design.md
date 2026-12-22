# M0：JS 插件运行与更新的技术验证

状态：验证范围草案，未建立工程、未安装依赖、未执行测试。本文先明确动手验证的目标，不能据上游文档宣称项目已支持对应能力。

> 后续已获用户授权收敛实施：先交付现有 CMS 的真实 JS 两阶段适配及 App 接入，记录在 [本轮实施计划](../plans/2026-12-22-js-cms-integration.md)。DOM/Promise/远程安装产品化不再作为这次 JSON 适配链的完成条件；当前实际能力见 [runtime README](../../../source-runtime-android/README.md)。本草案仍保留为后续能力验证清单，不等于全部已实现。

## 目标与顺序

在改造当前 App 前，用独立 library 模块及自动化测试验证真实 JS 技术链能否满足内容源 SDK，输出可复现证据和能力边界。不开发调试 App、Activity、Compose 页面或人工操作面板；这里的“宿主”指测试调用的引擎与原生桥代码。

```text
M0：真实 JS 运行、解析、取消、隔离、更新验证
    ↓ 必要能力通过，确定执行后端
M1：最小统一模型 + Fake Provider + 现有页面调试闭环
    ↓
M2：当前 CMS Provider 与正式多源接入
    ↓
M3/M4：JS、插件更新及可选浏览器能力产品化
```

M0 不重构 App、不改数据库、不把试验代码直接作为生产依赖。可在当前仓库新增独立目录的最小 Gradle 工程，使用独立 settings，不修改根 settings 或 App 依赖；此处仅约定范围，未授权安装 SDK/NDK、下载可执行插件或变更设备。真实 Android 测试须先检查 `adb devices`，无 device 时停止该部分并标未验证，不启动模拟器。

## 测试工程形态

独立工程仅包含 Android library `:js-runtime-probe`，不创建 application 模块，也不依赖 iCinema 的 `:app`。测试通过 JUnit 断言完整执行，无需用户点击页面：

| 测试位置 | 框架 | 验证范围 |
| --- | --- | --- |
| `src/test` | JUnit + coroutines-test + MockWebServer/本地文件 fixture | 协议校验、映射、版本/完整性、暂存与恢复、错误状态机；使用 Fake 引擎时明确只验证编排 |
| `src/androidTest` | AndroidJUnitRunner + AndroidX JUnit + 受控 fixture | 真实 Android QuickJS/FFI、Promise、DOM、网络桥、中断、限额、插件隔离及真实引擎参与的更新切换 |

预期运行入口为独立工程根目录的 `./gradlew :js-runtime-probe:testDebugUnitTest` 和 `./gradlew :js-runtime-probe:connectedDebugAndroidTest`；模块创建后才执行。instrumentation 所需测试 APK/运行载体由 AGP 测试任务生成，不等于要开发产品 App。若选择桌面 JNI 构建或 Rust 核心测试，可以补充本机验证，但不能替代 Android ABI 的集成证据。

发布、更新服务器均由测试 fixture 控制；测试使用临时目录注入存储位置，验证持久化场景时显式复用该目录创建新服务实例。这样调用、断言、故障注入和调试均由测试用例完成，不以页面可视化作为 M0 验收。

## 路线与取舍

1. **只用 Node/Fake Executor 试验。** 可快速校验协议，但无法证明 Android ABI、嵌入引擎、内存上限和中断，不足以结束 M0。
2. **独立 Android library 测试 + 现有 QuickJS Java/JNI 绑定。推荐优先探查。** Kotlin 桥短，贴近当前项目；须逐项确认绑定实际暴露的能力和分发 ABI，不能仅凭库名选型。
3. **独立 Android library 测试 + Rust rquickjs + UniFFI/JNA。** 若确有跨端需求，或候选 JNI 绑定无法满足必要资源控制，再验证此路线；必须跑通 Android FFI 链，不能以 macOS Rust 测试代替。

先检查候选 API/源码与许可，再固定依赖版本及引擎提交开展试验；选择满足要求且维护成本最低的一条，不同时建设两个产品 runtime。

2026-12-22 上游资料读取仅确认候选存在：

- [FongMi/quickjs-wrapper](https://github.com/FongMi/quickjs-wrapper)：README 描述 Java/JNI、owner thread、Promise future、Android arm64-v8a/armeabi-v7a 产物；没有因此证明其沙箱或全部 Host API 满足本项目。
- [rquickjs 文档](https://docs.rs/rquickjs/0.15.0/rquickjs/)：描述 Runtime/Context、模块加载和 futures 互操作；Android 目标构建及 Kotlin FFI 仍需单独验证。

## 两个受控试验插件

- **JSON Provider**：JS 构造请求、调用原生 HTTP、转换 fixture JSON，提供搜索/详情与分页。
- **HTML Provider**：JS 调用原生 HTTP，使用拟选择的 DOMParser/polyfill 提取标题、封面、相对链接和下一页，返回与 JSON Provider 同形的卡片。

数据来自 MockWebServer 或等价受控服务器，无第三方站点。测试服务器地址通过仅测试宿主的 fixture transport/明确配置放行；不得借试验把 localhost 或明文 HTTP 的例外写入生产插件权限。成功标准包含真实桥接与实际网络 I/O，单纯硬编码返回对象只能算启动自检。

JS 负责站点规则，宿主负责网络和受限能力。DOMParser 由选定库或桥提供并明确执行位置；不预设某个引擎自带 DOM。若改用原生 HTML 解析，需记录为方案变化，不能把宿主解析演示写成 JS DOM polyfill 已兼容。

## 核心验收及证据

| 验证项 | 最小验收结果 |
| --- | --- |
| 加载和调用 | 加载 UTF-8 JS，注册方法，Kotlin 按方法名和参数调用；非法协议/缺方法/非法返回结构有明确错误 |
| 数据边界 | 两个插件返回相同业务字段；桥内 JSON 转成 Kotlin 类型；调用方不解析原始平台字段 |
| Promise / 定时器 | await 请求和计时 Promise 能结束；异常拒绝可捕获；未决 Promise/定时器受调用预算控制 |
| 请求能力 | 参数、允许的请求头、站点内 Cookie、重定向、超时可观测；跨 Provider Cookie 不串用；请求与响应大小受限 |
| HTML | 选定选择器/属性/文本接口正确；相对链接解析为绝对 URL；包含实体/非 ASCII 的 fixture 正确；缺少必需字段返回 PARSE |
| 分页 | 页码或不透明 cursor 能进入站点规则；下一页和结束状态正确，不靠 UI 猜测 |
| 取消与超时 | 同步无限循环可中断；取消等待中的网络会终止实际 I/O；不能只结束 Kotlin 等待而留下 JS/网络继续运行 |
| 堆、栈和实例 | 在较低可配置试验限额内分别触发 OOM/递归限制；安全丢弃实例，下一次新实例正常；宿主分配和进程 RSS 另行观察 |
| 隔离与能力 | 每 Provider 独立 JS Runtime 和宿主身份；全局对象/状态/Cookie 不串用；无任意文件和任意远程模块加载 |
| 更新与恢复 | 本文下节 v1→v2 不重装 APK 生效；坏更新保留 v1；中断安装可恢复；调用不混用两个版本 |
| Android 运行 | 真实目标 ABI 上完成以上适用项目，记录设备/API/ABI/引擎和依赖版本；16KB 页兼容记录构建检查和实际覆盖范围 |
| 调试与预算 | Kotlin/桥断点、结构化错误可定位；分别测冷开/热调/HTML 解析与更新后首次调用，记录耗时及内存，不先宣称达到原文参考数字 |

初始 deadline、堆/栈和响应上限由验证配置明确记录，包含成功基线与受控超限输入；验证阶段不照搬原文 384MiB×6 的预算。测试异常路径必须在 Android 引擎上执行，Node 测试只能提供补充证据。独立 JS Runtime 不是 OS 进程隔离，不承诺能隔离 native crash。

## 调用链：证明 JS 能作为 Provider

```text
Kotlin：调用 search(关键词, 分页)
    ↓ JNI；或 UniFFI/JNA → Rust
真实 QuickJS：执行插件 search
    ↓ Host HTTP 桥（显式请求结构）
原生 HTTP：访问受控服务器，收到 JSON / HTML
    ↓
JS：字段转换或 HTML 提取 → 标准结果
    ↓ 桥内序列化与宿主校验
Kotlin：取得自定义业务对象
```

宿主关闭调用时必须一并收束请求、jobs/timer 和引擎生命周期；测试只验证有限功能子集，不因能执行任意 JS 语法就推断已有浏览器能力。

## 更新链：证明脚本更新机制

受控更新服务器提供索引：插件 key、version、apiVersion、最低宿主版本、脚本 URL、SHA-256。只下载开发者控制的试验插件；SHA-256 检查字节完整性，不证明发布者身份。正式产品须确定可信索引渠道或签名信任根，使用既有库验证。

```text
已激活 v1 → search 返回“v1 fixture”
    ↓ 检查可信索引和兼容性，获取用户已允许的更新
下载 v2 到暂存位置
    ↓ 内容校验 + 无能力预览 + key/版本/API 检查
创建候选实例 → init / 健康检查
    ↓ 成功才提交
原子切换 active 版本与 generation
    ↓
下次调用从 v2 创建实例 → 返回“v2 fixture”
```

- 插件内容存 App 私有可写目录，APK assets 只用于预置种子；运行时根据 active 记录读取，不尝试修改已安装 APK。
- v2 校验失败、语法错、协议不兼容、init 抛错/超时：丢弃候选，v1 仍可调用。安装恢复只使用已验证的旧版或完整候选，不执行半文件。
- 最小更新策略采用每 Provider 互斥门控：检查/下载可并行；候选健康检查、状态迁移和 active 切换在当前调用结束后串行执行，新调用等待并支持取消。此策略优先保证不混用版本，暂不优化无等待更新。
- 候选初始化写入暂存状态；提交时脚本、注册信息和状态通过 generation/事务记录共同切换；失败丢弃暂存状态，不能提前污染旧版 Cookie/状态。试验可用禁网 init 和受控存储验证事务，不宣称已有任意 init 副作用回滚能力。
- 提交后废弃旧暖实例，不继承旧 JS 全局变量；Cookie/配置/持久化只通过明确宿主契约加载。缓存键包含脚本内容标识和安装 generation。
- 注入安装阶段中断，验证重启恢复。至少覆盖下载半截、校验失败、候选初始化失败、提交前中断和切换后重启；不是只演示重新 eval 一段字符串。
- 脚本更新仅修改现有 Host 能力范围内的逻辑；新增原生能力、修改桥协议或更换引擎仍需宿主更新。

## 能力结论必须分级

| 分类 | 可以得出的结论 |
| --- | --- |
| JS 自身 | 请求规则、字符串/JSON 转换、分页算法、平台数据适配可以用 JS 表达 |
| 必须由宿主提供 | HTTP、Cookie、DOM 解析实现、定时器调度、状态存储、资源限制、插件安装和更新 |
| 需要额外设计并验证 | 用户登录验证、WebView 会话隔离、浏览器回退、媒体凭据会话、其他生态插件兼容 |
| 无法因此保证 | 自动执行完整网站、兼容所有 Node/browser API、通过所有站点验证、仅更新 JS 就能新增原生能力 |

WebView 登录/挑战交互不作为本次核心接入前提。M0 验证可以返回 LOGIN_REQUIRED / CHALLENGE_REQUIRED 且外层正确识别；若目标 Provider 必须依赖浏览器，应先追加该能力验证，再宣布该类 Provider 可接入。受控错误页不等于真实站点验证已通过。

## 交付和停止条件

交付独立 library 验证模块及可运行测试集、两份自有插件及 v1/v2 更新 fixture、复现命令、错误/超限/恢复证据、实测能力表（通过/失败/未验证）、所需 App/协议调整和后端选择理由。不交付单独的调试 App。记录 ABI、引擎/绑定提交、polyfill 版本及来源许可，避免调试与交付产物混版。

核心调用、DOM/JSON、真实取消、限额、隔离、更新任一必要项失败或未验证，不能宣布整体可行并进入 App 改造；先修复候选、改选后端或明确缩小首版能力。不把暂时试验代码直接并入生产架构。
