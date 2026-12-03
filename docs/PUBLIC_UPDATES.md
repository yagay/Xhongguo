# 公开更新通道

源码仓库 yagay/Xhongguo 保持 private。独立公开仓库 yagay/Xhongguo-release 仅发布经过签名校验的两个发行版 APK 和对应更新清单，不同步源码、提交、工作流日志、签名密钥或 PAT。App 匿名读取 https://github.com/yagay/Xhongguo-release/releases/latest/download/latest.json。

一次性设置：创建 Fine-grained personal access token，资源所有者 yagay，Repository access 只选 Xhongguo-release，Repository permissions Contents: Read and write（Metadata: Read 自动授予）。在私有 Xhongguo 仓库 Settings > Secrets and variables > Actions 中新增 Repository secret RELEASE_PUBLISH_TOKEN，直接粘贴 Token；不要提交到源码。原有签名 secrets 不变。手动从 rewrite 运行 Signed Release APK，先构建、测试、验证 APK 并生成 JSON，再优先发布 public Release，private Release 只作为非阻塞的可选镜像。公开发布先建草稿、上传两个资产，最后发布。凭据缺失或无法读取公开仓库时提前停止，发布前始终需要签名及回归验证。若私人 Release 返回 403，不阻止公开发布。不要在其他分支执行公开发布。

App 比较实际 Android versionCode，正式版使用 100000000 + Release workflow run number，原 Debug 编号保持不变（正式版优先，不自动降级）。签名不同的旧 Debug 安装不能覆盖安装正式版。下载限制来源、长度、SHA-256、包名、版本码及当前已安装签名；系统安装器最终确认安装。没有 Root/Hook、不静默安装，不暴露 Token。首次授权安装来源后需重新点击。未来修改版本系列时同步调整 UpdatePolicy、manifest 生成和测试；现有已发布资产不覆盖。

公开发布会拒绝将 latest 回退到较早的工作流版本；重复执行已经发布的版本不会覆盖正式资产。

Debug / Release 均仅手动触发（workflow_dispatch）；普通提交不触发编译。公开发布前检查 Token 和仓库读取权限，实际上传成功后才算发布完成。

签名信息解析兼容旧版 `Signer #1` 和新版 `V2 Signer:` 等格式。重复的同一证书可以合并，不接受多签名者、不同证书或仅公钥摘要。Release 构建前运行解析回归测试。实际 APK 仍须通过 apksigner verify。

## 发布验证记录（2026-12-03）

[v1.1.0-release.28](https://github.com/yagay/Xhongguo-release/releases/tag/v1.1.0-release.28) 已正式发布，公开资产 latest.json 和 Xhongguo-release.apk 均存在。[CI 46989394999](https://github.com/yagay/Xhongguo/actions/runs/46989394999) 的签名、单元测试、清单生成及公开上传成功。此记录不表示真机自动更新链路已经实际测试。维护流程参见 [BUILD_AND_RELEASE.md](BUILD_AND_RELEASE.md)。

## 双包名发行（新构建架构）

rewrite 从同一套源码构建 original（com.yagay.xhongguo）及 lsposed（io.github.yagay.xhongguo）。原版公开 APK / latest.json 不改名；LSPosed 版使用 Xhongguo-lsposed-release.apk / latest-lsposed.json。两版不可同时对同一宿主启用；配置可通过备份迁移。实际 CI 和真机结果单独确认。[双包名发行说明](DUAL_DISTRIBUTION.md)。

## 统一发布日志

正式版从上一公开稳定版对应源码 tag 汇总 `docs/changes/*.json` 的新增双语条目；`CHANGELOG.md` 与 Release 正文、两套更新 JSON、LSPosed 同步内容统一生成。完整 Git 提交记录仅进入私有 Actions artifact `Xhongguo-private-release-history`。App 显示版本说明并提供对应版本完整日志链接。公开说明禁止泄露私人源码或内部诊断，旧版 32 KiB 更新清单上限保留。详见 [发布日志维护](RELEASE_CHANGELOG.md)。
