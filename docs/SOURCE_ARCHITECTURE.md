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

### Video control reveal

`VideoGesturePolicy` 编解码双击行为，`VideoDoubleTapDispatch` 消费已验证的 `onDoubleTap`/`onDoubleTapEvent` 回调并去重，`ControlRevealController` 持有 Activity 生命周期内的临时状态。`LegacyUiController` 和 `PlayerControlCleaner` 共同释放并恢复原生控件清理；原生菜单动作走同一控制器，动态 Compose 合同或已验证的旧式垂直菜单承载入口。没有新的播放器、手势全局拦截或悬浮按钮。

`NativeDoubleTapBootstrap` observes actual listener registration before asynchronous APK discovery completes. It shares validated native callback signatures and the same per-method installation registry with DEX discovery, never replaces native listeners or consumes global touch events.

### Framework-first runtime configuration

`ModuleApplication` connects the public libxposed service; `ModuleRemoteConfig` publishes a schema-marked, monotonic revision snapshot from the durable module settings under the existing transaction lock. `RemoteConfigPolicy` validates types, bounds and playback-mode invariants. `HostSettingsMirror` reads framework preferences before Application/Activity initialization, observes revisions and maintains the existing target XML mirror. `Instrumentation.callApplicationOnCreate` initializes the same runtime settings engine in service-only target processes. A missing/invalid/stale replica uses cached settings, with bounded migration/compatibility Provider sync. Permanent writes use `ModuleSettingsStore.saveFromTarget`. Runtime/capability evidence and newly discovered menu labels remain in target storage until management access requests export. No extra resident service, system_server business logic, or hot-reload support is introduced.

### 右侧操作组
`PlayerControlPolicy.actionAliases` 将历史数字键统一映射为整组清理；`RightActionGroup` 在已验证右侧根内根据原生类型、语义标签和真实资源名解析完整操作槽位。优先使用已验证互连布局链的直接子项，拒绝混合、重复或未知角色，沿用可逆可见性及紧凑排列机制。不会按序号或屏幕坐标猜测。

### Independent shared dashboard migration (test branch)
When `useSharedUi` and `useIndependentCommon` are enabled, YCommon 0.2.21 renders the common tools sections, responsive evidence metrics and shared navigation surface color. Original source and older overlay mode remain intact. Existing host-specific update, multi-client evidence, configuration storage and playback hooks are not replaced.

The 0.2.22 independent test overlay now also delegates the complete home page layout and device/client status sections to CommonDashboardPages. The existing multi-client evidence, write callbacks, download and release channels remain local; rewrite and non-independent builds keep their original source.

### Unified independent dashboard shell (0.2.26)
The independent overlay uses CommonCatalogHost for the standalone root, four routes, status/navigation insets, theme-aware rebuilds, tab motion, retained offsets, shared evidence accordion/details and restore previews. Specialized SettingsSurface is attached as a feature extension; the same existing feature storage, composite playback widgets, host diagnostics and write validation remain in place. The raw legacy source and legacy build remain available for rollback.

### Shared icon migration (0.2.30)
The independent test overlay maps navigation, settings categories, tool actions and status to CommonIcons semantic IDs. Existing red-fruit launcher identity and raw fallback source remain intact. Standard and compact glyph geometry/tints are owned by YCommon.

### Category taxonomy (0.2.31)
Primary categories follow CommonCategories in independent builds; local metadata keeps identical titles in fallback builds. Audio settings are grouped with background playback; progress visibility uses player-control cleanup; download settings are a separate category; module appearance, entry, panel, compatibility and diagnostic groups are distinct. All preference keys, stored defaults and host contracts are retained. Old AUDIO and GESTURES route names canonicalize to their respective current destinations.
