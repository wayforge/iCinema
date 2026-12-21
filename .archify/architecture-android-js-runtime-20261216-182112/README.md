# Android JS 插件架构阅读指南

这是对 https://dpaste.com/67R9T9ZMQ.txt 的图解，不代表当前 Android 项目已经实现这些模块。

先打开 [架构图](architecture.html)，再打开 [一次搜索的时序图](search-sequence.html)。图中的组件可点击查看职责说明。

## 先把技术名称对上职责

| 名称 | 它实际做什么 | 你是否需要写业务代码 |
| --- | --- | --- |
| Kotlin / Compose / ViewModel | 发起搜索、展示结果、取消调用 | 页面和状态逻辑 |
| UniFFI | 从 Rust 接口生成 Kotlin 绑定和转换代码 | 声明要导出的原生 API |
| JNA | 供生成的 Kotlin 绑定调用 libcore.so 的 FFI | 通常使用生成代码即可 |
| Rust core-runtime | 管理插件实例、调度、超时、取消和安装更新 | 宿主基础设施 |
| rquickjs | 让 Rust 调用 QuickJS | 创建引擎、注册函数、eval 和调用方法 |
| QuickJS | C 实现的嵌入式 JS 引擎 | 不写站点业务；由它执行业务 JS |
| bootstrap / 共享运行时 JS | 定义 Host、桥包装、定时器和插件契约 | 插件 SDK |
| polyfills | 提供 DOMParser、URL 等所需 API | 文档没有指定具体第三方包 |
| 站点插件 JS | 拼请求、解析 HTML/JSON、返回标准数据 | 每个站点的适配逻辑 |
| 原生 HTTP / rustls | HTTP 请求和策略；rustls 负责 TLS | 文档没有指定具体 Rust HTTP 客户端库 |
| Android WebView | 在需要真实浏览器时验证和回退 | 平台回调及浏览器会话管理 |
| core-storage / 私有文件 | 加密状态、Cookie 持久化、注册表和插件文件 | 这条架构没有要求 Room |

## 两个边界，不要混淆

1. Kotlin → Rust：`SourceService.browse(...)` 经 UniFFI 生成的绑定和 JNA 进入 `.so`。这是 App 跨语言调用。
2. JS → 原生：插件的 `this.http.text(...)` 最终调用宿主注册的 `__hostCall("request", argsJson)`。这是脚本获得受限能力。

两条链在同一个方案中同时存在。QuickJS 并不会用 JNA 调 Rust；它通过嵌入引擎注册的原生回调进入宿主。

## 一个插件到底写什么

下面仅示意插件的职责；选择器和返回模型需按真实站点与宿主契约实现。

```js
Host.register({
  key: 'example',
  name: '示例站',
  version: '1.0.0',
  minAppVersion: '1.2.0',
  apiVersion: 2,
  domains: ['example.com'],

  async search({ keyword, page }) {
    const url = 'https://example.com/search?q='
      + encodeURIComponent(keyword) + '&page=' + page;
    const html = await this.http.text(url); // 真正的 HTTP 在原生执行
    const doc = Host.html.parse(html);     // 在 JS 引擎中解析
    return parseSearchDocument(doc);       // 插件自行实现站点字段提取
  }
});
```

页面只知道搜索接口和标准结果，不需要了解站点 CSS 选择器或返回的 HTML。站点改版后，替换该 JS 插件即可；原生桥增加能力或修复引擎仍需更新 APK。

## 原生核心在一次调用中维护什么

- 执行前：校验插件和参数，等待该插件串行锁及全局引擎租约，复用暖实例或冷启动实例。
- 执行中：限制内存和栈，驱动 Promise jobs 与定时器，把取消和 deadline 传给 JS 及原生阻塞操作。
- 请求中：校验域名和 HTTPS，分区 Cookie，限制请求/响应大小，按规则重试或回退 WebView。
- 执行后：封装结果；成功实例可复用，失败、取消、超时实例丢弃；持久化须按 flush 契约处理。

## Rust 路线与 Kotlin 路线怎么选

本次图解采用原文推荐的 Rust 路线：Kotlin → UniFFI/JNA → Rust → rquickjs → QuickJS。

如果只需要 Android，可采用文档给出的替代路线：Kotlin → QuickJS JNI 封装 → QuickJS，由 Kotlin/OkHttp 承担宿主能力。此时可以省去 Rust、UniFFI 和 JNA；插件协议、隔离和资源控制目标仍要实现。

## 阅读边界

图依据文档，不是实现审计或性能测试。独立 QuickJS Runtime 表示 JS 堆隔离，不表示独立 OS 进程。WebView 按插件隔离 Cookie 是文档要求，具体 Android 实现方案仍需补全。时序图纵轴只表示先后，不代表耗时。
