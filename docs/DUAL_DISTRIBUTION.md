# 双包名发行架构

同一套 rewrite 源码、Kotlin namespace、Hook 入口、资源、签名、版本与配置 schema，Gradle distribution 维度产生 original / lsposed 两个变体。只改变 Android applicationId 及由此派生的发行身份，不复制 Hook。

| 项目 | original | lsposed |
| --- | --- | --- |
| Application ID | com.yagay.xhongguo | io.github.yagay.xhongguo |
| Kotlin namespace | com.yagay.xhongguo | com.yagay.xhongguo |
| Hook 入口 | com.yagay.xhongguo.MainHook | 同左 |
| 设置 Provider | com.yagay.xhongguo.settings | io.github.yagay.xhongguo.settings |
| 宿主镜像配置 | lspilot_kejiyu | lspilot_kejiyu_lsposed |
| Debug | Xhongguo-original-debug.apk | Xhongguo-lsposed-debug.apk |
| 公开 Release APK | Xhongguo-release.apk（保留旧 URL） | Xhongguo-lsposed-release.apk |
| 更新清单 | latest.json（保留旧 URL） | latest-lsposed.json |

两版从同一公开 Release 读取各自清单，严格校验包名、版本、签名及散列。不能交叉覆盖安装。旧版原包名用户继续更新；切换发行版先备份设置、安装新包、恢复设置，关闭旧版 LSPosed 作用域并重启红果；涉及系统框架时重启手机。禁止同时启用两版对相同宿主或 system_server 的 Hook，避免重复注册。设置备份 schema 不变；日志目录及宿主镜像隔离。

## 手动构建

```sh
./gradlew :app:testOriginalDebugUnitTest :app:testLsposedDebugUnitTest :app:assembleOriginalDebug :app:assembleLsposedDebug
```

Debug 和 Release 均保持 workflow_dispatch。Release 同一密钥签名，验证两个 APK 的实际包名、Provider、入口与独立 scope，验证相同版本码及签名证书；公开发布四个文件。原版兼容旧更新清单 URL。LSPosed 版同时在公开仓库分发，官方仓库审核通过之后，可配置独立的 `LSPOSED_PUBLISH_TOKEN`（有权写入 Xposed-Modules-Repo/io.github.yagay.xhongguo 的 Token；确保仓库初始化、有描述及默认分支）。无 Token 时跳过官方同步，不影响公开发布。配置 Token 后官方发布使用 versionCode-versionName 标签；官方发布失败将报告工作流错误，但不会撤销已经公开的两个 APK。

## 维护

ModuleIdentity 由 BuildConfig 提供真实模块身份，不能在宿主 Context 上取 packageName 作为模块身份。Provider 使用 manifest placeholder；scope.list 按 flavor 单独打包；java_init.list 与源码 namespace 保持一致。纯设置 UI 无需引入 Hook。所有功能仍走统一通用/动态 Hook 架构。两套构建及真实设备上的配置同步、导入、更新、媒体与小窗须分别验收。
