# 当前源码架构（rewrite）

源码基线：2026-12-03 的 `d6fa926`，文档更新不改变功能行为。Kotlin 物理目录按职责组织，部分包声明仍为 `com.yagay.xhongguo.hooks`；不要按目录盲目重命名包或反射契约。

## 模块边界

```text
Xhongguo App
  MainActivity / SettingsActivity
    ├─ ui / settings / settings/policy：配置、展示、迁移
    ├─ app：官方红果下载、公开模块更新
    └─ diagnostics：状态、证据、ZIP
              │ ContentProvider / 已有跨进程配置通道
              ▼
MainHook → hooks（目标进程/系统框架）
  runtime → discovery → hook → 领域功能
       │         │          │
       │         └─ 验证与缓存 └─ 统一注册与异常隔离
       └─ 运行配置、会话、调度
  cleanup / playback / media / audio / presentation / quality / timeline
```

核心目录：`app/src/main/kotlin/com/yagay/xhongguo/`。

| 层 | 文件 / 目录 | 责任 |
| --- | --- | --- |
| 入口 | MainActivity.kt、MainHook.kt | 模块 UI、Xposed 入口 |
| 配置 | settings/、settings/policy/、ui/ | 统一设置 ID、默认值、父依赖、组合别名、搜索、预设、备份、渲染 |
| 独立 App | app/UpdateChecker.kt、app/UpdatePolicy.kt、app/OfficialHongguoDownloadPolicy.kt | 正式模块更新、官方红果渠道，不涉及宿主 Hook |
| 诊断 | diagnostics/ | 可用性、真实证据、日志和导出 |
| 通用合同 | hooks/discovery/、hooks/hook/、hooks/core/ | 原生合同解析、唯一匹配、共享注册、缓存及可逆状态 |
| 运行控制 | hooks/runtime/、hooks/host/ | 运行设置变更、页面/窗口与原生入口 |
| 播放 | hooks/playback/、hooks/media/、hooks/audio/ | 当前引擎与剧集、媒体发布、音频中断及恢复 |
| 展示 | hooks/presentation/ | 持续播放、音频条、视频宿主与小窗 |
| 质量与时间 | hooks/quality/、hooks/timeline/ | 画质、倍速、原生滑动释放、进度与时间 |
| 清理 | hooks/cleanup/ | 控件、导航、菜单、广告、可逆修改与遍历 |

### 当前 hooks 目录索引

- `hooks/audio/`
- `hooks/cleanup/ads/`
- `hooks/cleanup/controls/`
- `hooks/cleanup/menus/`
- `hooks/cleanup/mutation/`
- `hooks/cleanup/navigation/`
- `hooks/cleanup/traversal/`
- `hooks/core/`
- `hooks/diagnostics/`
- `hooks/discovery/`
- `hooks/hook/`
- `hooks/host/contracts/`
- `hooks/host/lifecycle/`
- `hooks/host/navigation/`
- `hooks/host/settings/`
- `hooks/media/`
- `hooks/playback/`
- `hooks/playback/episode/`
- `hooks/presentation/`
- `hooks/presentation/background/`
- `hooks/presentation/render/`
- `hooks/quality/`
- `hooks/runtime/`
- `hooks/timeline/`

测试位于 `app/src/test/kotlin/com/yagay/xhongguo/`；构建脚本位于 app/build.gradle、gradle/、.github/workflows/、tools/。上表目录以当前树为准，历史文档中的文件数不作为现行统计。

## 设置与运行链路

`SettingsSchema` 定义项目；`SettingsCatalog` 定义页面与依赖；`SettingsGroups` 组织显示；`SettingsConsolidation` 归并历史别名、复制、预设；`SettingsFeaturePolicy` 解释已配置、冲突、父项关闭、重启要求及未验证状态。配置通过共享存储/Provider 同步，`RuntimeSettingsEngine` 与 `RuntimeSettingsDelta` 等路由运行变化；不要为单一 UI 增加另一套配置。

## Hook 合同与失败隔离

`TargetNames` 仅表示真实包名与版本身份，AUTO 不携带旧混淆映射。优先公共 API，再通过 DEX 语义、类型、完整签名和结构约束验证候选。`NativeContractRegistry` 按加载器维护已确认合同，`NativeHookRegistrar` 统一物理注册，`HookBindingAudit`、`FeatureFaultGuard`、`FeatureTrace` 分别记录注册证据、隔离模块错误与记录实际效果。未知角色保留原生行为。

## 控件清理

原生菜单/列表模型过滤优先，原生显示前拦截、绑定后一次性绘制前处理和有界延迟兜底共享识别与可逆所有权。核心：`PlayerControlCleaner`、`FirstDrawCleanup`、`NativeViewHooks`、`LegacyUiController`、`RightControlPacking`、`ViewMutationRegistry`、`PlaybackTextCleanup`。回收复用时退还旧所有权，不扫描整页每一帧。暂停恢复、作用域切换、关闭设置均需处理。详见 [首次绘制](FIRST_DRAW_CLEANUP.md)、[引导气泡](PLAYER_GUIDE_CLEANUP.md)。

## 播放及媒体

系统媒体、应用内持续播放、迷你播放条和视频小窗以当前原生播放会话为中心，媒体信息与切集能力按已验证引擎/剧集和可见页面发布，不重复创建播放器。音频暂停恢复与用户主动停止区分；切集和资源释放必须保留原生行为。画质和预准备需避免重复设置及破坏滑动节奏。时间布局复用原生进度条空间，隐藏进度条时不强制绘制。

## 扩展要求

所有后续修改使用 [AGENTS.md](../AGENTS.md) 和 [强制 Hook 规则](FEATURE_HOOK_CONTRACT_RULES.md)。修改功能时同步设置元数据、使用说明、源码说明、合同证据与回归测试。不得把历史文档中的混淆名复制到新 Hook；不以编译成功冒充真机通过。

## 双包名发行（新构建架构）

rewrite 从同一套源码构建 original（com.yagay.xhongguo）及 lsposed（io.github.yagay.xhongguo）。原版公开 APK / latest.json 不改名；LSPosed 版使用 Xhongguo-lsposed-release.apk / latest-lsposed.json。两版不可同时对同一宿主启用；配置可通过备份迁移。实际 CI 和真机结果单独确认。[双包名发行说明](DUAL_DISTRIBUTION.md)。

## 设置文件命名与迁移

原版使用 `xhongguo_settings`，LSPosed 版使用 `xhongguo_settings_lsposed`。模块自身及宿主镜像统一走 `ModuleSettingsStore.prefs`。首次访问时按对应发行版迁移旧文件；新文件非空时优先保留新数据。迁移持久化及独立标记成功后清理旧文件；恢复默认设置不会重新导入旧文件。包名、Provider、设置键、备份 schema 和升级通道不变。源码与实际设备迁移分别验证。

### Native settings menu handoff

`NativeSettingsMenuHost` 接收经过验证的菜单点击，在独立原生弹出窗口中查找唯一匹配的已测量容器。`HostSettingsPanel` 统一创建 `SettingsSurface`，原生挂载和透明兜底共用配置存储。关闭沿用官方回调，失效时恢复原视图，不修改播放器 Surface。

`VideoMenuCleaner` 同时向两个入口传递过滤前全组样本；`NativeMenuExtensionArguments` 验证唯一字段、全部实测空值或相同枚举单例及构造后的字段回读。合同绑定与实际构造分开记录，异常只跳过当前入口。

### Video control reveal

`VideoGesturePolicy` 编解码双击行为，`VideoDoubleTapDispatch` 消费已验证的 `onDoubleTap`/`onDoubleTapEvent` 回调并去重，`ControlRevealController` 持有 Activity 生命周期内的临时状态。`LegacyUiController` 和 `PlayerControlCleaner` 共同释放并恢复原生控件清理；原生菜单动作走同一控制器，动态 Compose 合同或已验证的旧式垂直菜单承载入口。没有新的播放器、手势全局拦截或悬浮按钮。

`NativeDoubleTapBootstrap` observes actual listener registration before asynchronous APK discovery completes. It shares validated native callback signatures and the same per-method installation registry with DEX discovery, never replaces native listeners or consumes global touch events.

### Framework-first runtime configuration

`ModuleApplication` connects the public libxposed service; `ModuleRemoteConfig` publishes a schema-marked, monotonic revision snapshot from the durable module settings under the existing transaction lock. `RemoteConfigPolicy` validates types, bounds and playback-mode invariants. `HostSettingsMirror` reads framework preferences before Application/Activity initialization, observes revisions and maintains the existing target XML mirror. `Instrumentation.callApplicationOnCreate` initializes the same runtime settings engine in service-only target processes. A missing/invalid/stale replica uses cached settings, with bounded migration/compatibility Provider sync. Permanent writes use `ModuleSettingsStore.saveFromTarget`. Runtime/capability evidence and newly discovered menu labels remain in target storage until management access requests export. No extra resident service, system_server business logic, or hot-reload support is introduced.

### 右侧操作组
`PlayerControlPolicy.actionAliases` 将历史数字键统一映射为整组清理；`RightActionGroup` 在已验证右侧根内根据原生类型、语义标签和真实资源名解析完整操作槽位。优先使用已验证互连布局链的直接子项，拒绝混合、重复或未知角色，沿用可逆可见性及紧凑排列机制。不会按序号或屏幕坐标猜测。

画面比例使用独立的 `renderer-geometry` 合同，与显示模式存储、播放会话分开。评论发出与官方侧栏确认分离。参见 [原生播放与清理机制](NATIVE_RUNTIME_BOUNDARIES.md)。

播放器重测由窗口焦点及原生 Surface 事件驱动，经一次预绘制检查布局。横屏触摸复用现有分发 Hook，只有已确认的第二击进入模块动作。


### 刷剧过滤与推广清理

在广告与内容过滤总开关下，可独立隐藏小游戏、个人投稿、指定视频类型和题材、游戏直播广告、开屏、落地页、沉浸式广告、激励广告跳转以及评论区活动栏。24 项分类中，21 项广告及推广拦截默认开启，个人投稿、指定视频类型和指定题材过滤默认关闭。升级保留已保存的开关值。长按类型或题材行编辑编号（例如 1004、1007）或分类名称，保存并打开对应开关后刷新列表。关闭后重新加载可恢复。已缓存的内容可能需要重启。
依据 7.4.9.32 DEX 和 https://github.com/yagay/Xhongguo/tree/2b7397f4567a1711e2fd52058756619bd691a2f0 适配。沿用 LiveFeedRoutes，混合列表按原位置重映射，纯直播页保留，整批被过滤时尝试原生补载，双列表入口也在分发前过滤游戏，不模拟滑动。评论状态按 DEX 构造参数唯一匹配，验证序列化字段后复制参数。广告页按宿主包名、显式组件和页面签名在启动前拦截。静态匹配与真机效果分开验证。


广告与推广沿用各分类开关。开屏、广告落地页、沉浸式广告及激励广告跳转在已识别的启动路径上提前拦截。刷剧列表过滤已识别的广告和红包模型，片尾广告与广告图标在专用图层挂载前过滤。关闭后重新加载页面恢复。外部启动、未知组件及未匹配的数据保留原行为，实际覆盖范围需真机验证。


刷剧列表会在游戏卡片和推广组件选择渲染器之前再次过滤。已识别的整批过滤会在页面可见时延迟 350 毫秒请求原生补载，每轮最多三次，收到可用内容后重置。保留纯直播页，正常空响应不主动补载。刷新完成、首屏恢复和补载依赖当前 APK 的 DEX 调用关系及签名匹配，实际效果需真机验证。

Hooks 在横屏进入、原生画面绑定与手势触发时调用 NativePlaybackSession.reconcileLandscape。PlaybackStateCore.reownVisible 保留播放代次与所有权类型，并拒绝旧快照和待确认请求。

横屏首次双击播放或暂停时，若播放器尚未提供视频 ID，模块会核对当前窗口唯一可见的原生画面与已确认的播放器。切集请求未完成、画面归属不明或已知视频 ID 冲突时不接管。实际效果需真机验证。

横屏下滑切集后，双击播放或暂停会重新核对当前窗口的原生播放器、可见画面及可用的选集信息。调用前再次核对目标，切集冲突时停止。官方 7.4.7.32 和 7.4.9.32 的播放器接口已静态核对，连续切集效果仍需真机验证。

官方 7.4.7.32 和 7.4.9.32 的首页侧栏均由 VideoFeedTabLeftSlidePageKt 分派 SidebarSectionType。动态核对枚举转换、ordinal 调用和完整参数签名后，仅复制并过滤展示列表中的 GAME。无法确认签名或枚举时保留原列表。真机效果待验证。

底部导航从启动配置读取隐藏项。原生按钮加入导航栏后及首次测量前，按按钮类型处理首页、剧场、我的和商城。商城继续使用独立开关。首次绘制效果需在设备上验证。

HostHotfixPolicy 在包加载时读取框架快照，在包就绪时复核。通过 HotFixInitServiceApi、Reparo 配置返回类型和三个 void 方法的完整签名识别目标。只在同一加载器的三个入口全部注册后启用，保留原始补丁文件。修改开关后须重启宿主。

NativeMineBadgePorts 在 DOT 记录中保存显示方法读取的唯一 View 字段。对委托显示路径，验证同类布尔方法操作同一字段并调用可见性接口。NativeHomeNavigation 在主线程复查已绑定导航栏。

底栏电商：`BottomCommercePromoCleaner` 复用共享 DEX 合同、注册和日志，独立发现原生展示及 KMP 状态发布入口，按 APK 指纹缓存并校验完整签名。

## YSuite 插件入口

两种发行变体共享 MainActivity 的 YPlugin v1 intent-filter 和 Activity 元数据。运行时仍由原有入口及宿主 ClassLoader 管理；没有 YSuite 运行依赖。

YCommon 0.8 integration: the standalone module now exposes SDK status and opt-in language settings to the same-signed YSuite manager. Hook status is reported separately; existing Hook contracts, package identity, settings and persistence are unchanged. Device validation is pending.

### 分区域白名单

SurfaceAllowlist 管理分区和配置键；SettingsSchema 按唯一活动模式投影同一个设置列表，搜索、分组和批量操作使用相同投影，不改存储键。RuntimeSettingsDelta 按区域同步，保持原有原生合同、模型拷贝、去抖、恢复和 View 可见所有权。按已验证的模型过滤未知项，不新增通用全局 View 拦截。

SettingsGroups 将同区项目独立分组；分组计数和批量候选来自当前模式投影，共用模式键在当前播放器范围只显示一次。

长按菜单复用经验证的 MoreMenu 合同采集稳定枚举名，使用现有设置事务异步保存，两个模式共享发现记录但各自保存选择。重复或缺失 ID 保留，最多记住 64 个新 ID。

模块入口另行验证官方扩展项构造路径：仅当 DEX 证明唯一新增引用参数为显式空默认值、且运行时签名和字段写回一致时采用；未证明时沿用原有保守取样。菜单过滤不依赖该证据。 模块升级时，失效的菜单入口缓存必须先跳过注册，再重新扫描，以免旧值占用进程内不可替换的合同。

新版重启提示由 MainActivity 前台窗口和本机安装元数据判定；提示记录独立于配置备份，不使用安装广播或后台启动。

## 7.5.1.32 跨版本合同

首页分页与 KMP 下载选择采用独立动态合同；旧入口保留，未匹配时保持原生行为。详见[五版 APK 对照审计](APK_CONTRACT_75132.md)，实际效果仍需设备回归。

首页响应合同启动预验证及优先扫描；我的快捷入口与关联引导共享过滤展示模型，空列表清理关联提示。冷启动和关闭叉实际效果仍需真机回归。详见[APK 合同审计](APK_CONTRACT_75132.md)。

快捷排内推广卡片以 Mine 分页渲染器的类型转换与模型语义双重验证，随现有展示模型在绘制前过滤。它与独立大横幅及其关闭按钮分开；合同不唯一时保留原生项。

底栏领券合同：KMP 发布端在保留清空操作的前提下读取载体身份；独立原生弹窗由已验证的推广生产者定位实际入队器，读取原生 JSON 的任务标识，不 Hook 全局 PopupWindow。

PlaybackEventHub 在宿主生命周期前置分发媒体事件；SystemMediaBridge 与 BackgroundPlaybackLease 使用同一 NativePlaybackSession / PlaybackTransport 身份、代次、用户 epoch，PlaybackCoordinator 分次确认任务隐藏，复用动态包装器与通用传输 Hook。
