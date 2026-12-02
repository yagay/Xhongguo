# 公开更新通道

源码仓库 yagay/Xhongguo 保持 private。独立公开仓库 yagay/Xhongguo-release 仅发布经过签名校验的模块 APK 和 latest.json，不同步源码、提交、工作流日志、签名密钥或 PAT。App 匿名读取 https://github.com/yagay/Xhongguo-release/releases/latest/download/latest.json。

一次性设置：创建 Fine-grained personal access token，资源所有者 yagay，Repository access 只选 Xhongguo-release，Repository permissions Contents: Read and write（Metadata: Read 自动授予）。在私有 Xhongguo 仓库 Settings > Secrets and variables > Actions 中新增 Repository secret RELEASE_PUBLISH_TOKEN，直接粘贴 Token；不要提交到源码。原有签名 secrets 不变。手动从 rewrite 运行 Signed Release APK，先构建、测试、验证 APK 并生成 JSON，再发布 private Release 和 public Release。公开发布先建草稿、上传两个资产，最后发布。凭据缺失时公开发布失败，已生成的私有产物仍保留。不要在其他分支执行公开发布。

App 比较实际 Android versionCode，正式版使用 100000000 + Release workflow run number，原 Debug 编号保持不变（正式版优先，不自动降级）。签名不同的旧 Debug 安装不能覆盖安装正式版。下载限制来源、长度、SHA-256、包名、版本码及当前已安装签名；系统安装器最终确认安装。没有 Root/Hook、不静默安装，不暴露 Token。首次授权安装来源后需重新点击。未来修改版本系列时同步调整 UpdatePolicy、manifest 生成和测试；现有已发布资产不覆盖。

公开发布会拒绝将 latest 回退到较早的工作流版本；重复执行已经发布的版本不会覆盖正式资产。
