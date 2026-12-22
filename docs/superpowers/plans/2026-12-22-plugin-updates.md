# Plugin Updates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use executing-plans inline. 用户明确授权自主执行；不另行等待方案确认。

**Goal:** 公开Git仓库发布多个JS，SDK独立更新并在App启动时使用最新已激活规则。
**Architecture:** source-api不变；source-runtime-android增加PluginManager、严格manifest、受限下载与原子记录存储，复用QuickJS与PluginStore。App只组装并触发。
**Tech Stack:** Kotlin2.0.21、Java17、现有Zipline/OkHttp/Gson/Coroutines、gh、Python/Node发布工具。
**Spec:** `docs/superpowers/specs/2026-12-22-plugin-updates-design.md`

## Global Constraints
- 当前App分支不切换、不提交/推送；只公开独立插件仓库中的自有JS、测试、发布说明。
- 无后台、无GitHub token、HTTPS可信仓库目录、commit固定文件、禁重定向与Cookie。
- 多插件独立版本与本地文件；不扩真实源、不做聚合、不改业务表。
- 父取消传播，更新失败保持现有脚本；SHA仅完整性，仓库维护者为信任边界。
- adb devices在设备操作前；不启动模拟器。

## Review Focus
1. 远端清单ID/路径/版本伪造与跨仓库地址不能执行未知代码。
2. 版本元信息与源码不能分开提交、损坏记录必须回退内置版。
3. 并发/取消不能回退版本或混用正在执行的源码。
4. 限额必须覆盖无Content-Length正文，HTTP取消不得遗留工作。
5. SDK独立于App/Room/Hilt，启动更新不得阻塞首页。

### Task 1: 远程发布与插件身份
Files: 新公开库 `/Users/work/WorkSpace/wayforge/iCinema-plugins`；JsExecutor.kt、JsContentGateway.kt、PluginStore.kt。
Interfaces: PluginStore(..., pluginId="cms")；JsContentGateway(..., pluginId="cms")；install(script, expectedVersion?)；JsExecutor(config, pluginId)。
- [x] 添加不同plugin.key的真实执行测试，先RED再泛化身份校验，旧CMS测试继续GREEN。
- [x] 公开库只复制自有cms.js（v1.0.1）与diagnostics/update-probe.js；发布脚本验证身份/版本、生成commit固定URL清单；Node测试。
- [x] 使用gh创建wayforge/icinema-plugins，核对文件无敏感内容，独立commit/push；匿名Raw读取验证。

### Task 2: SDK独立更新管理
Files: 新PluginManager.kt、PluginManifest.kt、PluginDownload.kt、VerifiedPluginStorage.kt；sharedTest/PluginUpdateTest.kt。
Interfaces: PluginDefinition(id,bundledScript)；PluginManager(directory,manifestUrl,definitions,httpClient)；suspend refreshPlugins(): PluginRefreshResult；suspend installedVersions(): Map<String,String>；gateway(providerId,pluginId,baseUrl): ContentGateway。
- [x] 先写HTTPS+真实QuickJS测试：twoPluginsUpdateIndependentlyAndSurviveReopening，RED确认缺实现。
- [x] 严格解析清单/版本；实现独立HTTP限额/取消、摘要/UTF8/协议/身份校验及单记录原子存储；运行GREEN。
- [x] 补同版本改包/降级、坏hash/语法/身份/协议、部分失败、清单重复ID/跨仓库、chunked超限、重定向、取消、损坏记录和在途快照测试；补并发刷新只下载一次/拒绝旧清单、激活后网络失败保留可执行版本，已有防护通过。

### Task 3: 启动和真实远端验证
Files: ICinemaModule.kt、ICinemaApp.kt；androidTest/LivePluginUpdateTest.kt；模块README。
Interfaces: DI提供单例PluginManager；Application进程SupervisorJob+IO启动refreshPlugins，gateway跟随store源码。
- [x] 显式设备测试从公开库匿名下载两个插件并在QuickJS运行，重开恢复、版本可观察；默认不纳入CI。
- [x] App组装远端发布地址并启动后台更新，日志不暴露正文；构建/全仓test/lint/设备受控+live测试。
- [x] 安装APK后验证启动激活v1.0.1；发布v1.0.2后同APK启动更新，搜索→详情→非零进度播放回归，不清App数据。

### Task 4: 审阅与交付
- [x] 独立只读审阅；未发现已证实Critical/Important；README旧能力描述已修正。
- [x] 更新README、能力边界、发布流程及验证ledger；git diff --check，无生成产物或疑似凭据；App不提交。

## 执行记录
- 设计builder check：nothing important left；采用用户全程授权原地顺序实施。
- Ruling: 按仓库约束在当前分支实施，不建worktree；App不提交，公开库单独提交推送。计划文件即持久ledger，避免另建会被遗忘的提交范围。
- RED: 新PluginUpdateTest/身份参数先编译失败（缺PluginManager/PluginDefinition/pluginId）；Node发布器测试先因release.mjs缺实现失败。实现后真实JVM JNI+HTTPS套件通过，Node4/4通过。
- 发布库创建成功，首推因SSH publickey失败；改origin HTTPS，用单次git credential helper调用gh auth git-credential，不改全局配置，脚本commit d9b8c07、清单commit 6b41171已推送。
- Ruling: 使用新目录content-plugin-updates保存带摘要的原子记录；不读取旧实验content-plugins/cms/active.js，不删除旧文件，避免把无版本认证的实验脚本默认为远程可信基线。代价：曾手工安装的实验脚本需要重新发布或明确导入。
- 集成验证：gradlew test :app:assembleDebug :source-runtime-android:lintDebug :app:lintDebug exit0；App原有lint错误仍需如实记录，不宣称lint无问题。
- 首次设备运行25项中23通过、2项live因设备没有默认网络失败。检查发现Wi-Fi开启但未连接；用户连接网络后，同一代码重跑25/25通过、0跳过，含公开库匿名下载双插件/规则执行/重开恢复及真实CMS。
- 补并发/网络失败两项后，全仓test+assembleDebug+runtime/App lint命令exit0；source-api 2、runtime Debug/Release各25、App Debug/Release各172，零失败。设备最终27/27通过。
- 已覆盖安装APK且保留数据，SHA256=468483677aaddbf8cabbbc344a58afbf3ecd6e545b405e1831cb95dc9aef4d04；16:41:51启动日志cms1.0.1 UPDATED，设备持久记录确认为1.0.1/limit5；lastUpdateTime=2026-12-22 16:41:14，作为不重装验收前基线。
- 公开库1.0.2脚本commit f7e1e3e0bcee698d7786ff28a50a4a7685eed180：CMS limit5→6，diagnostic返回remote-update-1.0.2；Node先观察limit断言RED(5!=6)，实现后4/4 GREEN；清单commit e78ec42。
- 最终设备runtime 27/27通过、0跳过（新增并发/网络失败覆盖）；live日志当时为1.0.1，说明手机所在GitHub Raw缓存尚未更新，不能将该次通过声明为1.0.2实测。电脑匿名读取已为1.0.2，响应Cache-Control=max-age=300；不靠修改来源或放宽commit约束规避缓存。
- 首次本轮Maestro入口在“搜索影片”断言失败；截图/系统焦点证明系统快捷设置面板遮住App（用户连接网络后的界面状态），非页面产品错误。临时返回操作收起面板后重跑原入口，不改其断言。

## 最终验收与边界

- 公开库：https://github.com/wayforge/icinema-plugins ，public/main；最终清单commit e78ec42，两个脚本均固定f7e1e3e0bcee698d7786ff28a50a4a7685eed180。电脑匿名下载1.0.2及两项摘要匹配；Node4/4通过，公开库工作区干净。
- **不重装验证：** 16:41:51设备日志cms1.0.1 UPDATED；16:47:32日志cms1.0.2 UPDATED。读取私有记录确认version1.0.2、q.limit=6、记录摘要匹配；前后APK SHA256相同，lastUpdateTime均2026-12-22 16:41:14。此间未再次安装App或清数据。
- **真实远端执行：** 最终显式LivePluginUpdateTest 1/1通过，16:49:14日志 `versions={cms=1.0.2, update-probe=1.0.2} remoteRule=executed reopen=verified`；含新版诊断返回值、重开恢复、CMS真实分类和重复检查CURRENT。
- **真机受控/真实测试：** arm64/API36，完整27/27通过、0跳过；最后再单独验证最新1.0.2双插件。整套结果副本保存在临时目录 `plugin-update-final-27-tests.xml`，最终live日志 `plugin-update-live-102.log`。
- **UI：** 复用原Maestro入口完整48秒通过，截图确认实际画面、00:12 / 42:56、无加载指示，返回详情成功。JUnit在临时目录 `icinema-plugin-ui-final/result.xml`；入口及依赖前后指纹一致 `1d17ac70ac9dfbbefe0774ab0ed2b668d315b386b2cb1ecde887090a96cb6e68`。共享/项目YAML均无新增修改，仅临时收起系统面板。
- **审阅/静态检查：** 独立审阅及最终差异核对均未发现已证实Critical/Important。文档过时Minor已修；git diff --check通过；新增模块和公开库的凭据格式检查0匹配，未纳入build/.gradle/.git产物。
- **lint：** runtime无问题；App仍有既有 `PlayerContent.kt:44 UnusedBoxWithConstraintsScope`，1 error/91 warnings/1 hint。Gradle配置不因lint error失败，命令exit0不等于App lint全绿。
- **未覆盖：** 最低API24、其他ABI运行、16KiB页设备和Release安装。信任固定HTTPS仓库与写者，SHA仅完整性，未建签名密钥体系；业务逻辑错误不自动回滚，需发布更高版本。GitHub Raw存在缓存延迟，已实测且不承诺push后即时更新。
- App和两个SDK模块仍留在当前分支未提交、未推送；公开库独立提交推送。未扩源、未改业务数据表、未清历史/收藏/缓存。
