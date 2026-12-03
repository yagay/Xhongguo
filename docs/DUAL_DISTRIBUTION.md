# 双包名发行架构

同一套 rewrite 源码、Kotlin namespace、Hook 入口、资源、签名、版本与配置 schema，Gradle distribution 维度产生 original / lsposed 两个变体。只改变 Android applicationId 及由此派生的发行身份，不复制 Hook。

| 项目 | original | lsposed |
| --- | --- | --- |
| Application ID | com.yagay.xhongguo | io.github.yagay.xhongguo |
| Kotlin namespace | com.yagay.xhongguo | com.yagay.xhongguo |
| Hook 入口 | com.yagay.xhongguo.MainHook | 同左 |
| 设置 Provider | com.yagay.xhongguo.settings | io.github.yagay.xhongguo.settings |
| 宿主镜像配置 | xhongguo_settings | xhongguo_settings_lsposed |
| Debug | Xhongguo-original-debug.apk | Xhongguo-lsposed-debug.apk |
| 公开 Release APK | Xhongguo-release.apk（保留旧 URL） | Xhongguo-lsposed-release.apk |
| 更新清单 | latest.json（保留旧 URL） | latest-lsposed.json |

两版从同一公开 Release 读取各自清单，严格校验包名、版本、签名及散列。不能交叉覆盖安装。旧版原包名用户继续更新；切换发行版先备份设置、安装新包、恢复设置，关闭旧版 LSPosed 作用域并重启红果；涉及系统框架时重启手机。禁止同时启用两版对相同宿主或 system_server 的 Hook，避免重复注册。设置备份 schema 不变；日志目录及宿主镜像隔离。

## 手动构建

```sh
./gradlew :app:testOriginalDebugUnitTest :app:testLsposedDebugUnitTest :app:assembleOriginalDebug :app:assembleLsposedDebug
```

Debug 和 Release 均保持 workflow_dispatch。Release 同一密钥签名，验证两个 APK 的实际包名、Provider、入口与独立 scope，验证相同版本码及签名证书；公开发布四个文件。原版兼容旧更新清单 URL。LSPosed 版同时在公开仓库分发。独立的 Sync LSPosed Release 工作流在 Signed Release APK 成功后自动触发，也可以手动选择公开 tag（留空为 latest），无需重新编译或使用签名密钥。使用 RELEASE_PUBLISH_TOKEN 读取公开发行、LSPOSED_PUBLISH_TOKEN 写入官方仓库；固定证书、APK 包名、版本、SHA256 及更新清单均重新验证。仅同步 LSPosed 版 APK、SHA256SUMS.txt 和 signature.txt；同步双语 README/SUMMARY，保持已发布资产不可覆盖。官方同步失败不影响主 Release，可独立重试。

## 维护

ModuleIdentity 由 BuildConfig 提供真实模块身份，不能在宿主 Context 上取 packageName 作为模块身份。Provider 使用 manifest placeholder；scope.list 按 flavor 单独打包；java_init.list 与源码 namespace 保持一致。纯设置 UI 无需引入 Hook。所有功能仍走统一通用/动态 Hook 架构。两套构建及真实设备上的配置同步、导入、更新、媒体与小窗须分别验收。

## 独立同步（ListCleaner 模式）

手动运行 [Sync LSPosed Release](https://github.com/yagay/Xhongguo/actions/workflows/sync-lsposed.yml)，选择 main 或 rewrite，输入 `v1.1.0-release.29` 可补发已编译的首个双包名版本。固定证书来自实际成功签名的 release.29，保存在 `signing/release-certificate.sha256`；主编译和官方同步都校验。官方发布沿用 `versionCode-versionName` 标签和版本名标题。主仓库现有 tag 和 APK/JSON 文件名不变。官方 Description 由仓库管理员维护，避免要求额外管理权限。

## 统一发布日志

正式版从上一公开稳定版对应源码 tag 汇总 `docs/changes/*.json` 的新增双语条目；`CHANGELOG.md` 与 Release 正文、两套更新 JSON、LSPosed 同步内容统一生成。完整 Git 提交记录仅进入私有 Actions artifact `Xhongguo-private-release-history`。App 显示版本说明并提供对应版本完整日志链接。公开说明禁止泄露私人源码或内部诊断，旧版 32 KiB 更新清单上限保留。详见 [发布日志维护](RELEASE_CHANGELOG.md)。
