# 构建与发布

## 环境和分支

当前开发与发布分支 `rewrite`，默认分支 `main` 保留历史代码和手动 Release 工作流入口。不要将 main 当作当前源码。JDK 17 / Android SDK 37.0 / Gradle Wrapper 9.0.0 / AGP 8.13.0 / Kotlin 2.1.0。minSdk 29，targetSdk 34；Material 实际依赖 1.12.0，libxposed API 102.0.0。版本以 Gradle 文件为准。

## 本地测试

```sh
python3 tools/verify_universal_mapping.py
python3 tools/verify_module_identity.py
python3 tools/verify_hook_policy.py
python3 -m unittest discover -s tools -p test_update_manifest.py -v
./gradlew :app:testOriginalDebugUnitTest :app:testLsposedDebugUnitTest :app:assembleOriginalDebug :app:assembleLsposedDebug
```

Hook policy 默认比较 HEAD 与父提交；可通过 HOOK_POLICY_BASE 指定有效基线。源码门禁是有限静态规则，不代替合同审核和真机验收。不要将签名材料提交到仓库。

## GitHub Actions（rewrite）

普通提交不触发 rewrite 编译，两个工作流均为手动 workflow_dispatch。Debug： [Debug APK](https://github.com/yagay/Xhongguo/actions/workflows/debug.yml)，选择 rewrite，构建及运行回归测试。Debug 产物位于对应运行的 Artifacts，通常使用测试签名，不能承诺覆盖正式签名版。

Release： [Signed Release APK](https://github.com/yagay/Xhongguo/actions/workflows/release.yml)，Run workflow → rewrite。只允许 rewrite 发布。默认分支必须存在相同的手动工作流入口，避免 Run workflow 消失。

### 发布步骤

1. 通用 Hook 门禁、版本清单解析测试、公开仓库访问检查。
2. 读取原有签名 Secrets 并校验签名文件，不输出密钥。
3. Release 单元测试和构建，校验 APK 签名、LSPosed 入口及资源。
4. 从真实 APK 元数据与签名证书生成 latest.json，校验包名、版本、大小、SHA-256；兼容新版 V2 Signer 与旧版 Signer #1 输出。
5. 私人 CI 保留 Artifacts；公开仓库先草稿上传 APK 与清单，再发布正式 Release；旧任务不能将 latest 回退，已发布资产不可被该流程覆盖。
6. 可选镜像至私人 Releases，失败不阻断已经完成的公开发布。

所需私库 Actions Secrets：KEYSTORE_BASE64、KEYSTORE_PASSWORD、KEY_ALIAS、KEY_PASSWORD、RELEASE_PUBLISH_TOKEN。发布 Token 仅授权公开仓库 Contents: Read and write；不要发到聊天或写入 APK。

## 版本与下载

正式版 `1.1.0-release.<run number>`，versionCode = 100000000 + Release run number；Debug `1.1.0-test.<run number>` 使用原测试编号 20261128 + run number。以实际 versionCode 比较，不混用两个工作流序列。正式版安装后普通 Debug 可能属于降级；签名不符不能覆盖。更改版本系列时同步 UpdatePolicy、生成器和回归测试。

公开 [最新正式版](https://github.com/yagay/Xhongguo-release/releases/latest) 提供 Xhongguo-release.apk、latest.json。GitHub 自动生成的源码压缩包仅包含公开发布仓库的文件，不包含私人源码。

## 验收

最新已确认发布：v1.1.0-release.28 / [CI 46989394999](https://github.com/yagay/Xhongguo/actions/runs/46989394999)。构建和公开发布成功，真机升级仍须验证。发生错误先检查失败步骤：Token 访问、依赖网络、编译、签名、清单解析、公开上传；修复后启动新的 Run workflow 使用新提交，不重试旧源码。

## 双包名发行（新构建架构）

rewrite 从同一套源码构建 original（com.yagay.xhongguo）及 lsposed（io.github.yagay.xhongguo）。原版公开 APK / latest.json 不改名；LSPosed 版使用 Xhongguo-lsposed-release.apk / latest-lsposed.json。两版不可同时对同一宿主启用；配置可通过备份迁移。实际 CI 和真机结果单独确认。[双包名发行说明](DUAL_DISTRIBUTION.md)。

## 统一发布日志

正式版从上一公开稳定版对应源码 tag 汇总 `docs/changes/*.json` 的新增双语条目；`CHANGELOG.md` 与 Release 正文、两套更新 JSON、LSPosed 同步内容统一生成。完整 Git 提交记录仅进入私有 Actions artifact `Xhongguo-private-release-history`。App 显示版本说明并提供对应版本完整日志链接。公开说明禁止泄露私人源码或内部诊断，旧版 32 KiB 更新清单上限保留。详见 [发布日志维护](RELEASE_CHANGELOG.md)。

## 设置文件命名与迁移

原版使用 `xhongguo_settings`，LSPosed 版使用 `xhongguo_settings_lsposed`。模块自身及宿主镜像统一走 `ModuleSettingsStore.prefs`。首次访问时按对应发行版迁移旧文件；新文件非空时优先保留新数据。迁移持久化及独立标记成功后清理旧文件；恢复默认设置不会重新导入旧文件。包名、Provider、设置键、备份 schema 和升级通道不变。源码与实际设备迁移分别验证。

长按菜单容器修改须运行 `NativeMenuBoundsTest`，并真机检查原生容器挂载、关闭/返回、搜索、切集、窗口失效与透明面板降级；Debug 构建通过不代表原生容器已命中。

双击行为和控件临时显示改动运行 `VideoGesturePolicyTest`、`DexGestureDiscoveryTest`、`SettingsSchemaTest`；真机检查官方双击点赞、禁用、单次切换、原生长按菜单动作、退出/切换页面及独立广告过滤。回调消费统计不等于确认点赞已被阻止。

### Framework configuration regression

Debug/Release 新增 libxposed service 102.0.0 依赖；两发行身份使用各自框架模块命名空间和已有本地设置文件。`RemoteConfigPolicyTest` 验证未配置、类型异常、完整空恢复、配置回滚保护、动态键和备份元数据隔离。真机检查：升级保留配置、服务连接、关闭模块界面、杀掉模块进程后红果冷启动、首次双击、跨进程下载、永久设置、断连重连和旧框架兼容。状态仅按需导出，不将旧证据误报为实时。

右侧清理回归覆盖旧数字配置兼容、两个页面独立开关、恢复默认、批量复制及语义识别拒绝混合角色；真机验证点赞、评论、收藏隐藏和恢复。

构建工具链使用 AGP 9.2.1、Gradle 9.4.1、JDK 17、内置 Kotlin 和 SDK 37.0，以符合 libxposed service/interface 102.0.0 的 AAR 要求；保留原有 targetSdk、minSdk 及签名流程。

Debug 工作流也运行 `python3 tools/test_native_runtime_boundaries.py`，保护独立测量合同、评论身份校验及首帧清理边界。此检查不替代宿主真机验证。

横屏恢复迭代新增视口拉伸与横屏点击识别回归测试。Original Debug 产物不等同于签名 LSPosed Test。

## YSuite 插件入口

现有双发行变体继承同一 YSuite 插件声明；包名、签名、版本和同步策略不变。验证合并清单包含插件入口，真机发现另行检查。

YCommon 0.8 integration: the standalone module now exposes SDK status and opt-in language settings to the same-signed YSuite manager. Hook status is reported separately; existing Hook contracts, package identity, settings and persistence are unchanged. Device validation is pending.

### 分区域白名单

白名单开发验证用 Original Debug 与 JVM 回归，`-PxhongguoArm64Debug=true` 仅限制此 Debug 构建的 native ABI，不改变两套正式版签名或发布流程。

## 7.5.1.32 跨版本合同

首页分页与 KMP 下载选择采用独立动态合同；旧入口保留，未匹配时保持原生行为。详见[五版 APK 对照审计](APK_CONTRACT_75132.md)，实际效果仍需设备回归。

首页响应合同启动预验证及优先扫描；我的快捷入口与关联引导共享过滤展示模型，空列表清理关联提示。冷启动和关闭叉实际效果仍需真机回归。详见[APK 合同审计](APK_CONTRACT_75132.md)。

后台播放时序修改使用现有 Original arm64 Debug 和签名 LSPosed Test 工作流执行回归测试，不触发正式发布。
