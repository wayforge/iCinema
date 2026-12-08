# 资源域名迁移设计

## 目标与范围

按用户批准的方案 B，更新电影天堂 API，并在网络请求边界兼容公告中的三个旧资源域名。覆盖 Coil 图片、共享 OkHttp 的 HLS 摄取/下载/投屏代理和 Media3 直连；不修改数据库、下载标识、广告规则或缓存键，不清空既有数据。

## 证据与限制

2026-12-08，https://dyttzy.tv/ 公布采集接口 api.dyttcj.com，以及以下替换规则：

- vod.dyttimage.com → img.dytt-tupian.com
- vip.dytt-tvs.com → svip.dyttplay1.com
- play.phimgood.com → play.dyttzyv.com

当前电脑实测旧 API 连接失败；新 API 分类、详情返回有效 JSON，新封面和两个播放域名的抽样主/子清单返回 200。新旧 API 全量 ID 一致性无法在旧接口不可达时证明，需抽查既有 ID；设备网络和实际播放仍须另行验证。

## 方案比较

- A：只换 API，成本低，但未覆盖历史记录和下载中的旧链接。
- B（用户批准）：新 API + 单一域名规则 + 请求边界接入，覆盖现有入口且无需新增依赖。
- C：远程规则/自动测速/故障切换，新增服务和状态，不在本次范围。

## 设计

- 使用已有 OkHttp HttpUrl 精确匹配 host，仅改 host，保留协议、端口、编码后的路径、查询参数和片段。未知 URL、已迁移地址、局域网及本地资源不变。
- 共享 OkHttp 添加应用拦截器，在发起请求前迁移 URL，保留请求方法、Range 等请求头和请求体，不自行重试或关闭 TLS 校验。
- ICinemaApp 实现 Coil ImageLoaderFactory，复用 Hilt 注入的共享客户端，图片模型仍保留原 URL。
- Media3 在 HTTP upstream 外使用内置 ResolvingDataSource；DefaultDataSource 继续处理本地资源，DataSpec 仅更换 URI。
- HLS 相对地址解析、缓存读写和下载任务仍使用原始 URL；迁移发生在传输层，不批量改写播放列表或持久化字段。
- 新增诊断仅记录资源类别、host、HTTP 状态或异常类别，不记录查询参数或响应体；不顺带重构现有全仓日志。
- 不引入依赖、不自动回退旧域名、不额外猜测 vip.dytt-play.com 等其他域名的替换关系。

## 验收

单测覆盖域名白名单、恶意后缀、编码/签名参数、幂等、请求方法和 Range/HEAD、错误传播、重定向、HLS 相对清单/密钥/分片与原 URL 标识、Media3 DataSpec。执行 JVM 测试、Kotlin 编译和可行的构建检查；无法执行的检查明确记录。设备验证先 adb devices，无设备不启动模拟器。无需提交或发布。
