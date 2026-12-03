# Mandatory feature and Hook contract rules
- Stable feature ID = persisted preference key. Preserve IDs and migrate only explicitly. All UI and persisted settings are exported automatically.
- Stable route ID = semantic technical role. Register with HookBindingAudit, add FeatureTraceCatalog mapping and anchors. Do not use obfuscated names as IDs.
- Record discovery/match/register/trigger/effect separately. APPLIED requires actual local effect or verified native dispatch. Record missing/blocked/error/restoration/isolation where relevant. No observation is not failure.
- Prefer stable SDK, verified reflection, bounded DEX semantic discovery. Fingerprint caches, revalidate loaded classes, reject ambiguous candidates. Never install arbitrary guessed hooks or auto-patch code from logs.
- Record code-defined signatures/roles only. No credentials, URLs, titles, raw user/video identities, payloads, arbitrary error messages.
- Every feature change must include tests, dedicated effect/failure instrumentation and contract metadata. Existing UI/settings and working fallback paths must be preserved.
- ZIP: FEATURE_MANIFEST.json, FEATURES.txt, features/<package>/*.json; per-process snapshots are bounded and kept separate from rotating log tails. Old reports retained. Registration-only/unmapped routes remain explicitly unresolved.
- New APK workflow: compare anchors, inspect changed bytecode, refine query, validate unique candidate, test previous/new signatures, CI and real-device checks. No speculative self-modifying Hook.

## 永久强制开发规范：通用 + 动态 Hook

适用范围：全部后续功能、修复、性能优化和重构；纯模块逻辑无需创建 Hook。

### 实现优先级

1. 稳定公开接口及真实运行时对象（优先，无版本绑定）。
2. 宿主语义结构与能力验证：类型继承、参数及返回类型、模型字段结构、控件角色和页面/播放会话身份。
3. 对混淆代码使用有界 DEX 语义发现，以实际 APK 的指纹和 ClassLoader 为边界缓存候选；发布前重新验证完整合同且必须唯一。不同版本不复用未经验证的成员。
4. 不能唯一确认时，记录未匹配或不支持，放行原生行为。禁止以硬编码混淆名、旧资源 ID、方法位置、模糊字符串、版本号作为唯一依据。

### 开发完成标准

- 共享发现、注册、诊断、异常隔离和恢复机制；不新增重复 Hook 或高频反射扫描。
- 复用 NativeContractRegistry、ContractResolver、NativeHookRegistrar、HookBindingAudit、FeatureFaultGuard、FeatureTrace。清理功能优先在原生模型/绑定/首次绘制前处理，保留有界兜底。
- 所有配置变更、作用域切换、控件复用、退出及重启应可恢复；未确认角色不得误隐藏原生控件。
- 新合同应测试正常匹配、歧义、缺失、签名变化和安全回退；记录来源 APK 与证据。已有精确历史兼容路径只可在原证据范围内保留，不得扩大。
- Debug 与 Release 均执行通用 Hook 源码检查；检查为静态回归护栏，不能代替语义评审及真机验证。
- 必须说明未覆盖、未验证和性能风险，禁止以普通 CI 通过代替全部功能验收。

### 代码审查清单

提交前回答：是否存在稳定公共接口？是否复用已有合同/组件？动态匹配依据是什么？唯一候选如何证明？失配时能否保留原生行为？是否可恢复？是否有版本隔离缓存、日志及回归测试？是否已验证实际效果？

不允许绕开门禁或为了通过检查而把固定值转移到常量、别名、拼接字符串或其他文件。任何必要的历史兼容例外须在对应合同文档中明确列出 APK 证据和边界，并经过人工审查；不得用例外代替动态实现。

## 文档验收

所有功能行为、名称、父依赖、默认值和发布方式变更应同步现行文档；历史笔记保留为带日期的证据。文档首页、使用说明、功能参考、源码架构、兼容性和构建发布入口见 [文档中心](README.md)。未验证状态必须明确标注，不复制过时说明作为当前事实。
