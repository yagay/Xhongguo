# 公共 UI 双路径试验

默认构建完全保留当前 Xhongguo test 的原 UI、业务代码、设置键、资源和 Hook。
不删除、不覆盖、不移动 app/src/main/kotlin 下的原始文件。

- 普通构建：`bash ./gradlew :app:assembleOriginalDebug`
- 公共 UI：`python3 tools/checkout_independent_common.py`，然后
  `bash ./gradlew -PuseSharedUi=true :app:assembleOriginalDebug`（默认独立 YCommon）
- 旧公共来源：`git submodule update --init common-ui-upstream`，然后 `bash ./gradlew -PuseSharedUi=true -PuseIndependentCommon=false :app:assembleOriginalDebug`。
- 回退：省略该参数或使用 `-PuseSharedUi=false`，不需要回退提交或清空设置。

common-ui-upstream 固定指向 YDouyin 的 45c18e2420e1f6c5ed570862212a58d89c328a90。
共享构建在 build/generated/commonUi 生成临时源代码树，替换通用组件并通过薄适配器连接原设置策略。
原来的 MainActivity、UiTheme、UiComponents 等文件都保留原样。
设置业务渲染器、运行状态、日志、Hook 仍由 Xhongguo 管理。
两个构建路径分别跑测试和 Debug 构建；没有修改 Release 发布逻辑。
公共 UI 兼容性、视觉效果尚需真实设备验证，稳定前不删除旧实现。

## 第二阶段公共核心
公共构建额外委托标准设置行、首页卡片、单组展开、关键词搜索、串行保存调度及 FeatureTrace 有界证据账本。复合设置、事务约束、原生面板、备份 schema、诊断文件存储路径及宿主 Hook 仍由原项目持有。所有转接只发生在生成源码树；原始源码和默认构建不变。

## 第三阶段
公共构建共用页面位置、收藏更新、搜索历史和 SAF 备份文件读写（64 KiB 上限）。双方备份 schema、校验、存储、恢复语义保持独立。转接使用 Python 3 生成临时源码；旧 UI 构建不加载可选 Gradle 脚本。任何源码锚点或固定版本不匹配都明确失败，不覆盖原始源码。

## 第四阶段：诊断 ZIP 写入
公共构建委托 ReportZip.writeTree，保留原来的目录结构、文件名和 UTF-8 内容。所有诊断采集、权限、脱敏与报告生成逻辑仍归 Xhongguo，原始 ModuleDiagnostics.kt 不修改。写入前拒绝绝对路径、路径穿越及文件/目录冲突。

## 第五阶段：搜索控件与面板尺寸
公共构建使用 CommonSearchField 的主题搜索输入框、文本监听及 IME 提交；使用 PanelGeometry 的面板高度、拖动比例计算。原有搜索结果、页面导航、窗口生命周期、安全区、宿主视频保护、设置范围与记忆逻辑均保留。原始 SettingsSurface.kt 与 InAppSettingsPanel.kt 不修改。

## 第六阶段：编辑弹窗
公共构建使用 CommonSettingsEditors 的单选弹窗、百分比滑块、数字输入控件。原有复合事务、校验、默认值和保存回调保持不变。原始 SettingsEditors.kt 不修改。test 的 libxposed service 依赖与 API 对齐为 102.0.0，修复上一轮两种构建均无法解析 102.0.1 的问题；运行时兼容性仍需验证。

## 第七阶段：设置页面基础渲染
公共路径共享滚动容器、分组收藏选择器、恢复默认确认及防止程序刷新触发保存的 BindingRefresh。原始 SettingsSurface.kt 不修改。为满足 libxposed 102.0.0 的 AAR metadata，test 使用 AGP 9.2.1、Gradle 9.4.1、compile SDK 37.0，保留 targetSdk 34 与 minSdk 29；迁移到 AGP 内置 Kotlin。编译与真机效果待验证。

## 第八阶段：独立 Hook 公共基础
可选公共路径从 common-hook 加载有界反射解析缓存和角色依赖失效计算，不改变红果 DEX 查询、具体 Hook 策略或缓存格式。原始 ContractResolver 与 DexRoleCache 保留。另对两条构建路径共有的 LifecycleEvidence 做 API 37 可空任务信息兼容修复；公共 UI 的布局类型错误由上游修复。未进行真机验证。

## 第九阶段：注册与熔断基础
可选路径的 NativeHookRegistrar 委托公共 RegistrationGate，保留同一 member + physicalId 的去重、注册中保护和失败后释放预约。只读观察器、修改型拦截器、证据审计和原始注册器均保留；未接入 YDouyin 的自动解注册和重扫策略。FailureFuse 已供 YDouyin 使用，Xhongguo 的原有错误隔离尚未迁移。

## 第十阶段：延迟任务生命周期与修复许可
公共路径的 EpochTaskGroup 使用 CallbackEpoch 统一取消代际与替换任务修订号；原有 Handler token、任务移除、锁及调用端生命周期检查保持不变。YDouyin 的注册器使用同一代际机制与 RepairPermit，保持每个逻辑注册最多一次修复、解除旧句柄后再安装。Xhongguo 未接入自动修复执行器，原始源码保留。

## 第十一阶段：可逆控件状态与弱引用
公共路径使用 common-hook 的 WeakIdentityStore 与 ReversibleValue；VisibilityLedger、OwnedPropertyLedger、宿主控件匹配、多 owner 仲裁、重试和生命周期保持原逻辑。通过生成树 typealias 保持源码兼容，原始 WeakIdentityStore 不删除。YDouyin FeedAppearance 使用同一弱身份容器与可逆值检查。仅比较标量无法区分宿主恰好写入相同数值的情况，仍需真机验证。

## 第十二阶段：有界控件树遍历
公共路径的 UiTraversalEngine 使用 BoundedTree 的 BFS 与祖先查找，保留扫描内子节点缓存、标签更新、阶段失效与各功能裁剪规则。YDouyin 菜单使用同一库的 DFS，保留 600 节点、18 层、单文本可点击祖先限制。原始红果源码保留。增量扫描调度及资源名称索引仍由各项目负责，性能待真机验证。

## 第十三阶段：增量扫描与任务调度
公共路径将 CoalescedWorkQueue 转接到 DeadlineQueue 的 EARLIEST 策略，保持最早截止时间与最新任务，保留各功能原有扫描频率及主线程约束。DirtyRootQueue、ResourceNameIndex 通过生成树 typealias 使用公共实现，原始文件不删除。YDouyin PlaybackPulse 使用 LATEST 策略；菜单布局事件每帧最多一个待执行扫描，初次立即扫描，窗口退出取消。YDouyin 尚未迁移增量根队列或资源名索引。

## 第十四阶段：APK 指纹与缓存身份
可选公共路径使用 ApkInventory 读取 base/split APK ZIP 中央目录，统一版本号、更新时间、文件信息、DEX 名称、大小与 CRC 的 SHA-256 指纹。保持红果 32 MiB 单 DEX、768 MiB 总量、128 条目限制、角色依赖校验、现有缓存格式与扫描策略。新指纹会一次性使旧缓存失效；无法可靠读取清单时不复用旧缓存。CRC 和文件元数据不是 APK 签名验证。原始 DexContractDiscovery 保留。

## 第十五阶段：候选与解析结果
公共路径的 DexCandidatePool 使用 DiscoveryEvidence.Pool 管理跨 split 候选去重、容量溢出与不可恢复的当前轮失效；DexRoleCache 保留原有 Outcome 名称和缓存格式，通过公共判定区分 MATCHED、NO_MATCH、AMBIGUOUS、DEFERRED、ERROR。保留各角色结构验证、DEX 解析器、依赖与重试调度。YDouyin 使用相同结果分类但保持 DexKit 原始候选计数，避免把重复结果误判为唯一。原始源码不删除。

## 第十六阶段：统一诊断证据判定
公共路径 FeatureTrace.report 使用 EvidenceAssessment 区分发现、匹配、注册、触发及实际效果记录。只有直接 feature ID 对应的 APPLIED 可以显示 EFFECT_RECORDED，公共路由证据不能证明单个功能生效；异常、隔离、恢复和阻塞单独列为历史观察。原 JSON schema、ZIP 格式、最新版本过滤和原始源码保持。YDouyin 增加当前 guard 判定及修复排队和重新注册日志；未新增所有功能的 APPLIED 埋点，仍需验证。

## 第十七阶段：独立构建与版本锁
YCommon 0.1.0（实验版）有独立 UI / Hook AAR 构建与公共 API 名称清单。Xhongguo 默认仍使用原始源码；公共路径同时固定 Git 提交、语义版本和 sourceLayout，校验未修改的公共源码及唯一适配锚点。更新必须同步 gitlink、common-ui.lock、common-ui.version.json；回退时一起恢复对应版本的适配文件。立即回退原始实现可用 `-PuseSharedUi=false`，无需切换 gitlink。尚未切换 AAR 消费方式，完整 ABI 和真机兼容仍待验证。

## 第十八阶段：剩余公共层审查与配置生命周期
可选公共路径 RequestSlot 使用 IdentitySlot，ActivityLifecycleCore 及其余请求消费者自动复用精确身份保护；RuntimeSettingsDelta 委托 ConfigDelta 比较快照和订阅前缀。YDouyin ServiceBridge 使用同一个 IdentitySlot，仍按原有连接选择策略处理死亡通知。两个项目的设置写入、远端副本协议、服务选择、Activity 回调执行、宿主匹配及实际效果证据仍独立。独立 AAR 0.1.0 构建已经成功，尚未改为 AAR 消费；原始源码保留。

## 第十九阶段：可选 AAR 消费模式
YCommon 0.1.1 增加本地 AAR 哈希和提交校验。先初始化锁定 submodule，在 common-ui-upstream 内执行 `bash gradlew -p common-build :ui:assembleRelease :hook:assembleRelease`、`python3 common-build/check_api.py`、`python3 common-build/aar_manifest.py write`，然后在 Xhongguo 根目录执行 `bash gradlew -PuseSharedUi=true -PuseCommonAar=true :app:testOriginalDebugUnitTest :app:assembleOriginalDebug`。生成树保留宿主适配器但不再复制公共 Kotlin/Java 类，资源由 AAR 与现有 App 资源合并（App 优先）。CI 增加独立 aar 矩阵。默认原始源码、可选公共源码两种模式仍保留。AAR 接入兼容性及真机效果尚待验证。

## 第二十阶段：独立仓库迁移准备
YCommon 私有仓库已独立导入 0.1.1 公共源码与构建流程。当前 consumer 继续锁定已知 YDouyin 提交，待跨仓库访问授权及 AAR 验证通过再切换。修正滚动位置适配锚点：唯一默认校验仍生效，明确声明的两处重复表达式须同时匹配并替换。已静态复查全部 62 条适配规则。

## 第二十一阶段：独立依赖来源
增加 `-PuseSharedUi=true -PuseIndependentCommon=true`，从 common-independent 读取锁定 YCommon 0.1.1；叠加 `-PuseCommonAar=true` 使用已校验 AAR。独立路径仍需符合原有适配版本，使用单独生成目录。手动 CI `Independent YCommon consumer` 需要 `YCOMMON_READ_TOKEN`，仅授予私有 YCommon Contents 读取权限。未配置时明确失败，不影响原有三种构建。默认与旧 submodule 均保留。

## Public YCommon repository
YCommon is now public. No cross-repository PAT or `YCOMMON_READ_TOKEN` is required. Independent consumer CI uses the default read-only GitHub Actions token, checks out the exact locked commit, and automatically runs on dependency/integration changes. Existing build defaults and rollback modes remain unchanged.

## 第二十三阶段：独立依赖正式成为公共模式默认来源
独立 YCommon 源码与 AAR CI 均成功。仅 `-PuseSharedUi=true` 时默认选独立仓库；不传该参数仍是原始 Xhongguo，普通 Debug 与 Release 工作流无变化。独立 AAR 需先构建 common-independent 下的两个 AAR 和清单，再叠加 `-PuseCommonAar=true`。旧 YDouyin submodule 源码/AAR 由 `-PuseIndependentCommon=false` 显式选择，其兼容工作流保持三模式测试。新 checkout 脚本只创建不存在的目录，现有目录只校验，不自动重置。依赖升级需显式更新 lock 与适配版本并重新验证；不自动拉取最新主分支。前文旧公共来源命令为历史记录。真机验证和旧实现删除仍未进行。

## 第二十四阶段：模块回调异常边界
独立 YCommon 升级至 0.1.2。生成层 SettingsExecutionCore 的模块自有配置订阅回调委托 CallbackBoundary，仍保留 pending 集合、依赖顺序、重入/下一轮重试；异常报告失败不影响其他订阅者。原生方法调用不进入公共异常边界，致命错误不吞掉。独立版本专用适配补丁与旧公共来源分开，旧 0.1.1 submodule 和原始实现不受影响。YDouyin 使用相同异常分类及回调边界，保留独立熔断与重装机制。红果完整 FeatureFaultGuard 和物理 Hook 自动重装尚未迁移。
