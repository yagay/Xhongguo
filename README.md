# Xhongguo · X红果

基于 libxposed API 102 的 Android LSPosed 模块（现行模块包名 `com.yagay.xhongguo`）。

**[下载最新正式版 APK](https://github.com/yagay/Xhongguo-release/releases/latest)** · [当前开发分支 rewrite](https://github.com/yagay/Xhongguo/tree/rewrite) · [现行 README](https://github.com/yagay/Xhongguo/blob/rewrite/README.md)

> 默认分支 main 保留历史源码及工作流入口。以下内容介绍当前 rewrite 正式发布线，不表示 main 的历史代码已同步。

## 当前功能

播放设置（四种画质、倍速、音频暂停恢复、滑动优化、手势）、后台与小窗（系统媒体、应用内持续播放、迷你播放条、视频小窗）、播放器显示（进度条、时间及集数、沉浸显示）、界面清理（按首页/全集分别隐藏控件、浮层引导、菜单、导航、我的页面）、广告与内容过滤、外观、模块入口、设置备份恢复与诊断。后台、小窗和原生 Hook 效果以实际客户端验证为准。

推荐红果国版 7.4.7.32，源码静态参考 7.4.7.67；Android 10+，API 102。模块与红果 APK 独立更新。模块首页自动检测公开发布，签名和完整性校验后由系统安装器确认。

## 现行文档（rewrite）

- [功能使用说明](https://github.com/yagay/Xhongguo/blob/rewrite/docs/USER_GUIDE.md)
- [控件与菜单参考](https://github.com/yagay/Xhongguo/blob/rewrite/docs/FEATURE_REFERENCE.md)
- [源码架构](https://github.com/yagay/Xhongguo/blob/rewrite/docs/SOURCE_ARCHITECTURE.md)
- [兼容性与诊断](https://github.com/yagay/Xhongguo/blob/rewrite/docs/COMPATIBILITY.md)
- [构建与发布](https://github.com/yagay/Xhongguo/blob/rewrite/docs/BUILD_AND_RELEASE.md)
- [强制通用/动态 Hook 开发规范](https://github.com/yagay/Xhongguo/blob/rewrite/AGENTS.md)
- [全部文档](https://github.com/yagay/Xhongguo/blob/rewrite/docs/README.md)

源码保持私人；公开仓库只发布签名 APK 和版本清单。手动 [Signed Release APK](https://github.com/yagay/Xhongguo/actions/workflows/release.yml) 选择 rewrite。QQ群 106204749。

## 上游源码

[KEJIYUNB/hongguo 1.1.1](https://github.com/KEJIYUNB/hongguo/tree/2b7397f4567a1711e2fd52058756619bd691a2f0) 合入 upstream/，不引入上游 CI。原 main 模块使用 `:app:assembleDebug`，上游模块使用 `:upstreamApp:assembleDebug`。两个模块包名相同，请按需选择一个安装。
