# 「最近更新」列表缓存实施计划

> 在当前工作区执行，保留已有未提交改动。

**目标**　首页先显示最近一次成功返回的第一页，并尝试更新。

**设计**　[「最近更新」列表离线缓存](../specs/2026-12-10-latest-videos-cache-design.md)

- [x] 为 `LatestVideosStore` 增加测试，覆盖重建读取、空结果覆盖与无效快照。通过 `AtomicFile` 在应用私有目录写入卡片和时间戳。
- [x] 在 `CmsRepositoryImpl.getVideoList` 区分「最近更新」第一页的显式空列表和缺失列表。`RepositoryHomeBizPort` 只读写这一页的快照。
- [x] 在 `HomeViewModel` 接入缓存读取和后台刷新。`HomeReducer` 区分首次失败与保留旧内容的失败，测试空结果和恢复逻辑。`DiscoverPage` 使用 `VideoGrid` 在列表上方显示轻提示及重试。
- [x] 运行 Debug 和 Release 单测（各 122 项通过），构建 Debug APK 和 AndroidTest APK，检查 diff。
