# 片库广告过滤规则入口实施清单

用户已批准设计并要求 apply，当前会话直接实施。

**Spec:** `docs/superpowers/specs/2026-12-14-library-ad-rules-design.md`

- [x] HomeActivity → HomeScreen → HomeShell → MinePage 传递 `onOpenAdFilter: () -> Unit`，HomeActivity 调用既有 `HlsAdFilterActivity.start(this@HomeActivity)`；生产入口必传，HomeShell 展示宿主保留空回调默认值以兼容既有布局调用，预览显式补齐。
- [x] MinePage 偏好中增加既有 LibraryEntry，标题“广告过滤规则”，副标题“查看已标记规则与最近识别记录”，沿用 Material outlined 图标与按钮语义；HomePreview 补齐回调。
- [x] 检查全部调用点、Manifest 既有注册、规则页无需播放参数／返回 finish；Java17 assembleDebug、git diff --check；在线设备覆盖安装保留数据。
- [ ] 人工验证片库入口、规则数据与返回位置。未实际操作则明确标记未验。

约束：不改存储／识别／播放器，不新增测试／依赖、不清数据、不提交或推送，不创建 worktree。

验证记录：最终 assembleDebug 通过（3秒）、git diff --check 通过；设备 `RZGL415DRCK` 在线后覆盖安装返回 Success。APK SHA-256：`773f0fb4526a4a6b72718a615ce175b8331399f08dabf29fc4e1f8e3067679b6`。本轮仅静态调用链检查与构建，未进行独立复核或设备点按；入口外观、点击后规则与返回片库位置待人工验收。未运行／修改自动化测试、未清数据、未提交／推送。
