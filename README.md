# Xhongguo · X红果

基于 libxposed API 102 的 Android Xposed / LSPosed 模块，为红果免费短剧提供播放体验优化、界面精简、独立设置和运行诊断。原版包名 `com.yagay.xhongguo`，LSPosed 发行版 `io.github.yagay.xhongguo`。本说明以 **rewrite** 当前代码为准，不将历史实现或已注册 Hook 当作真机已验证功能。

**[下载最新正式版 APK](https://github.com/yagay/Xhongguo-release/releases/latest)** · [所有正式发布](https://github.com/yagay/Xhongguo-release/releases) · [功能使用说明](docs/USER_GUIDE.md) · [源码架构](docs/SOURCE_ARCHITECTURE.md) · [文档索引](docs/README.md)

交流群：QQ群 **106204749**（模块工具页可点击复制群号）。

## 下载与安装

- 本仓库为私人源码仓库，公开发布仓库 `yagay/Xhongguo-release` 只存放签名 APK 与更新版本信息，不公开源码。
- Android 10（API 29）及以上；设备需具备兼容 libxposed API 102 的 Xposed/LSPosed 环境。一般 Hook 需要启用模块并勾选红果国版作用域；外部媒体音频监听另需系统框架作用域，首次启用后重启手机。
- 安装正式签名 APK → 启用模块及作用域 → 打开 Xhongguo，启用模块总开关及所需功能 → 重启红果并检查运行状态。旧 Debug 签名可能不同，不能直接覆盖；如需更换签名先备份设置。
- 首页支持自动和手动检查公开正式版，下载后校验 APK 的 SHA-256、包名、版本及签名，再由 Android 系统安装器确认。首次需授权安装未知来源应用；不使用 Root 静默安装。
- 红果客户端与模块是两个独立 App；模块工具页「下载正式版」跳转官方红果发布渠道，不提供转存红果 APK。

## 当前客户端适配

| 类型 | 源码现行记录 |
| --- | --- |
| 推荐红果国版 | 7.4.7.32（74732），官方发布渠道会滚动更新 |
| APK 静态分析参考 | 7.4.7.67；不代表所有功能已真机验证 |
| 目标包名 | `com.phoenix.read` |
| 其他版本 | 使用独立 AUTO 模式发现当前能力，不套用旧版本混淆映射 |
| 国际版 | 保留内部兼容标识，当前没有明确支持版本；不作为当前 UI 的适配承诺 |

[红果官网](https://hongguoduanju.com/download) · [应用宝官方版](https://sj.qq.com/appdetail/com.phoenix.read) · [适配与诊断说明](docs/COMPATIBILITY.md)

## 功能概览

| 功能页面 | 当前功能 |
| --- | --- |
| 播放设置 | 官方默认 / 最高画质 / 流畅优先 / 画质与流畅平衡；默认倍速；原生延迟释放；禁用视频双击、下拉刷新与顶部下滑；音频焦点、外部媒体及通话暂停/恢复 |
| 后台与小窗 | 系统媒体后台播放；同一原生播放会话的持续音频、迷你播放条、视频小窗；普通暂停/停止保护、比例、主题和小窗失败兜底 |
| 播放器显示 | 首页/全集独立进度条隐藏、全局隐藏、播放时间、时间样式、当前集数标签、状态栏/手势小白条、禁止红果自动调整亮度 |
| 界面清理 | 首页刷剧与全集独立控件隐藏、右侧控件压缩间距、暂停恢复、清屏预设、导航、我的快捷入口与侧边菜单、长按/弹幕菜单 |
| 广告与内容过滤 | 已适配的刷剧信息流广告、剧情插入、暂停、片尾、漫剧插片、推广组件、金币/金宝箱、红包、我的推广与直播过滤 |
| 其他设置 | 主题、密度、配色、通知栏快捷菜单、长按菜单模块入口、下载限制数值、历史兼容配置 |
| 首页 / 状态 / 工具 | 运行概况、打开/重启红果、检查更新、逐项状态、Root 检查、配置备份/恢复、官方红果下载、日志导出 |

播放器功能引导气泡（收藏、搜图等）和搜同款热点属于独立的浮层清理选项，保留原按钮与正常操作反馈；不承诺未知自绘浮层全部识别。后台与小窗、普通停止保护等属于条件性或实验性能力。VIP 历史设置不代表会员权益已实现，VIP 图标配置没有独立显示 Hook。

详细的分类、实际开关名称和依赖关系见 [功能使用说明](docs/USER_GUIDE.md) 及 [控件与菜单参考](docs/FEATURE_REFERENCE.md)。

## 开发与构建

- 当前开发和签名发布分支：`rewrite`；`main` 是历史分支及手动工作流入口，不代表当前模块实现。
- JDK 17、Android SDK 36、minSdk 29、targetSdk 34、Gradle 9.0.0、AGP 8.13.0、Kotlin 2.1.0、libxposed 102.0.0；实际直接依赖 Material 1.12.0。
- **所有修改必须遵守通用 Hook 优先、动态 Hook 匹配**。复用稳定接口和公共发现、验证、注册、诊断、恢复机制；拒绝猜测混淆成员或旧 APK 资源 ID，无法确认时安全降级。
- `rewrite` 的 Debug 与 Release 工作流只手动触发；普通源码修改不自动编译。Release 从 rewrite 执行，签名、测试及完整性校验通过后发布公开 APK。

[AGENTS.md](AGENTS.md) · [强制开发规范](docs/FEATURE_HOOK_CONTRACT_RULES.md) · [构建与发布](docs/BUILD_AND_RELEASE.md) · [公开更新机制](docs/PUBLIC_UPDATES.md)

## 支持与验证

遇到功能不生效时，在红果中复现后，从模块首页或工具导出诊断 ZIP。关注 `REPORT.txt`、`FEATURES.txt`、`FEATURE_MANIFEST.json` 以及各进程日志；Root 未授权时目标进程日志可能不完整。分享前检查个人信息。运行状态的「已注册 · 效果待验证」不是确认功能已成功。

截至 2026-12-03，公开发布 `v1.1.0-release.28` 的签名构建、回归测试、版本清单生成及公开发布均已通过（[工作流](https://github.com/yagay/Xhongguo/actions/runs/46989394999)）。真机效果仍需逐项验证。

历史技术来源和阶段记录保留于 Git 历史与 [docs/README.md](docs/README.md)。本模块仅用于个人学习和技术交流，使用时应遵守适用法律及服务规则。

## 双包名发行（新构建架构）

rewrite 从同一套源码构建 original（com.yagay.xhongguo）及 lsposed（io.github.yagay.xhongguo）。原版公开 APK / latest.json 不改名；LSPosed 版使用 Xhongguo-lsposed-release.apk / latest-lsposed.json。两版不可同时对同一宿主启用；配置可通过备份迁移。实际 CI 和真机结果单独确认。[双包名发行说明](docs/DUAL_DISTRIBUTION.md)。

## 统一发布日志

正式版从上一公开稳定版对应源码 tag 汇总 `docs/changes/*.json` 的新增双语条目；`CHANGELOG.md` 与 Release 正文、两套更新 JSON、LSPosed 同步内容统一生成。完整 Git 提交记录仅进入私有 Actions artifact `Xhongguo-private-release-history`。App 显示版本说明并提供对应版本完整日志链接。公开说明禁止泄露私人源码或内部诊断，旧版 32 KiB 更新清单上限保留。详见 [发布日志维护](docs/RELEASE_CHANGELOG.md)。

视频长按设置入口优先复用可验证的官方弹出容器；未匹配时使用独立的透明设置面板。原生容器的大小、遮罩和关闭行为由红果管理，需真机验证。

双击视频行为可选择官方默认点赞、禁用双击或临时显示/隐藏被清理的播放控件；支持在官方长按菜单加入同一操作。临时状态不写入清理配置。

### 运行核心与设置同步

支持 LSPosed Remote Preferences 的框架优先读取框架配置，保留目标进程本地有效缓存。日常播放与临时手势操作无需启动独立设置界面；永久设置写入、首次迁移、旧框架兼容和按需诊断仍有受限桥接通道。

播放器右侧点赞、评论、收藏使用整组隐藏开关，旧数字设置自动兼容。

短剧画面比例、横屏评论与清理验收见 [原生播放与清理机制](docs/NATIVE_RUNTIME_BOUNDARIES.md)。

横屏返回与双击的恢复范围见[原生播放与清理机制](docs/NATIVE_RUNTIME_BOUNDARIES.md)。


### 刷剧过滤与推广清理

在广告与内容过滤总开关下，可独立隐藏小游戏、个人投稿、指定视频类型和题材、游戏直播广告、开屏、落地页、沉浸式广告、激励广告跳转以及评论区活动栏。新增选项默认关闭。长按类型或题材行编辑编号（例如 1004、1007）或分类名称，保存并打开对应开关后刷新列表。关闭后重新加载可恢复。已缓存的内容可能需要重启。

