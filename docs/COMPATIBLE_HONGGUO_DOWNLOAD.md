# 红果适配版本发布

当前只提供国版 7.4.7.67 / 74767（com.phoenix.read）。原始 APK 的 SHA-256 固定为 af92873f9e37d984c69adfa4afcaa7a8205facf128c217cceeeab730522f453c（来自 docs/architecture/rewrite-acceptance.md）。
不把第三方下载页、其他版本、修改版或未实际获取的 APK 当成已发布文件。

发布前确认有权重新分发原 APK。操作方式：
1. 在 GitHub Releases 创建草稿，标签 hongguo-compatible-7.4.7.67，目标 rewrite，附件名 hongguo-7.4.7.67.apk。不要手动发布草稿。
2. 修改 rewrite 分支 compatibility/publish-request.json，把 approved 改为 true。若有经授权的原始 APK HTTPS 直链，可填写 source_url 代替草稿上传。
3. Publish compatible Hongguo APK 工作流检查完整 SHA-256、原始 APK 签名、包名、版本及大小，再生成 manifest.json 并发布为 prerelease，不改变 Xhongguo 模块 latest release。已发布的版本不覆盖。
4. 工具页面下载前读取独立 Release 的 manifest.json，下载后校验文件大小、固定 SHA-256、版本、包名、签名证书，与已安装红果签名比较，通过 FileProvider 交给系统安装器。首次安装需要用户授权。不会静默安装、卸载或绕过降级限制。
5. 缺少发布文件时显示未发布；不提供未经适配的最新版。新适配版本需要同步更新本地审核指纹及版本允许清单，不能仅靠远程 JSON 扩大信任范围。

目前未上传 APK，需取得精确原包或授权直链。此流程不证明所有 Hook 在真机上均有效。
