# Xhongguo repository instructions / 永久开发要求

## 强制原则：通用 Hook 优先，动态 Hook 必须

此规则适用于本仓库所有后续修改，包括新增功能、修复、重构、兼容适配、性能优化、UI 与设置变更。所有开发者和自动化编码代理均须遵守。不能以临时修复、赶工、CI 通过为理由绕过。

1. 优先使用稳定 Android / VideoShop / TTVideoEngine 等公共接口；能共用的逻辑必须归入现有统一组件，不按页面或版本重复实现。
2. 对必须使用的宿主内部接口，采用运行时能力探测、DEX 语义发现、结构及完整方法签名验证、唯一候选匹配和动态注册。固定混淆类名、字段名、方法名、资源 ID、方法索引或版本判断不能作为唯一匹配依据；禁止旧版本猜测兜底。
3. 复用 NativeContractRegistry、ContractResolver、NativeHookRegistrar、HookBindingAudit、FeatureFaultGuard 和 FeatureTrace；不新增平行注册/缓存/清理引擎。纯模块 UI 不需要 Hook 时不得为满足规则而引入无意义 Hook。
4. 匹配不唯一、接口缺失、结构变化或运行失败时，保留原生行为，单项安全降级并记录诊断；禁止盲目全局拦截、修改宿主共享对象、重复调用原生方法或依据日志自动执行猜测的 Hook。
5. APK 更新时按实际包名、版本、ClassLoader 和必要指纹重验合同；不得把旧 APK 的映射当成新版合同。现有经证实的历史路径可保留，但修改到的路径须优先迁移为通用/动态实现。
6. 新增或修改功能必须保留设置 ID 与原有有效行为，并更新合同证据、回归测试及可逆恢复策略。记录发现、匹配、注册、触发、实际效果、异常隔离和恢复；编译成功不等于功能验证成功。
7. 完成前运行源码门禁和 CI，注明仍需真机确认的项目。不得声称所有未来 APK 永远兼容，也不得把未验证功能标记为完成。

详细规则：[Feature and Hook contract rules](docs/FEATURE_HOOK_CONTRACT_RULES.md)。

## Enforcement

Universal/dynamic-first is a mandatory engineering constraint, not a UI preference. The static CI gate rejects newly introduced obvious fixed obfuscated class lookups, hardcoded app resource IDs, and bypasses of the shared physical hook registrar. A passing gate is necessary but not sufficient: review semantic discovery, failure isolation and real-device evidence separately.

## 文档同步要求

每次新增功能、修改行为、调整设置名称/归类或更改发布流程时，同步更新 README、docs/USER_GUIDE.md、docs/FEATURE_REFERENCE.md、docs/SOURCE_ARCHITECTURE.md、docs/COMPATIBILITY.md、docs/BUILD_AND_RELEASE.md 中受影响的内容。更新说明基于实际源码与运行证据，不将历史笔记、计划、UI 配置、注册记录或 CI 成功描述为功能已经真机生效。保持 main 的现行说明入口与 rewrite 文档指向一致；公开发布仓库只同步用户可见功能与下载说明，不公开私人源码及内部诊断信息。

## 双包名发行（新构建架构）

rewrite 从同一套源码构建 original（com.yagay.xhongguo）及 lsposed（io.github.yagay.xhongguo）。原版公开 APK / latest.json 不改名；LSPosed 版使用 Xhongguo-lsposed-release.apk / latest-lsposed.json。两版不可同时对同一宿主启用；配置可通过备份迁移。实际 CI 和真机结果单独确认。[双包名发行说明](docs/DUAL_DISTRIBUTION.md)。

新增功能禁止硬编码发行 applicationId；统一通过 ModuleIdentity 识别发行身份。必须保留双变体编译、独立设置、更新清单和真实 APK 身份校验。

正式发布构建与 LSPosed 同步分离。仅从已公开的已签名 LSPosed 变体同步；固定证书、包名、版本、哈希及清单校验必须保留，不允许覆盖不一致的同版本资产，不需要重新签名。同步文档位于 docs/lsposed，中文英文 section 标记必须一致。默认分支同步工作流与 rewrite 的工作流保持一致。

## 强制发布日志维护

每次用户可见功能、修复、性能、兼容、界面、发布流程修改都须新增唯一 `docs/changes/YYYYMMDD-topic.json`，结构为 category（feature/fix/performance/ui/compatibility/release）、zh、en。每条中英文均为真实且可公开的单行变更说明；禁止包含私人代码、日志、Token、未验证效果。已经发布的片段不可修改或删除。正式版以最近公开稳定版在私有源码的 tag 为基线，自动汇总新增片段、中英文说明、提交数及升级说明。完整 Git 提交记录仅保存在私人 Actions artifact，不公开私人提交内容。两套 JSON、公开/私有 Release、LSPosed 同步正文与 App 更新提示共用同一生成结果；旧版 manifest 32 KiB 限制不改变。修改功能时同步 docs/lsposed/README.md、README.en.md 的对应段落，保持 section 标记一致；SUMMARY 仅在模块定位变化时修改。

## 命名与发行身份

应用身份统一 Xhongguo，不新增历史上游品牌命名、旧包名、旧存储路径或配置文件名。`SettingsFileMigration` 是唯一允许持有旧设置文件名的运行时边界；正式访问必须走 `ModuleSettingsStore.prefs`，禁止绕过迁移或恢复旧名称。`tools/verify_brand_identity.py` 通过全仓库 tracked UTF-8 文本扫描防止重新引入；依法保留第三方许可证及必要署名，若扫描命中真实版权声明须人工审核而不是删除署名。历史 Git 提交不改写。
