# 公共 UI 双路径试验

默认构建完全保留当前 Xhongguo test 的原 UI、业务代码、设置键、资源和 Hook。
不删除、不覆盖、不移动 app/src/main/kotlin 下的原始文件。

- 普通构建：`bash ./gradlew :app:assembleOriginalDebug`
- 公共 UI：`git submodule update --init common-ui-upstream`，然后
  `bash ./gradlew -PuseSharedUi=true :app:assembleOriginalDebug`
- 回退：省略该参数或使用 `-PuseSharedUi=false`，不需要回退提交或清空设置。

common-ui-upstream 固定指向 YDouyin 的 8737a202a37c52ff328f08b64addb423f5aefb62。
共享构建在 build/generated/commonUi 生成临时源代码树，替换通用组件并通过薄适配器连接原设置策略。
原来的 MainActivity、UiTheme、UiComponents 等文件都保留原样。
设置业务渲染器、运行状态、日志、Hook 仍由 Xhongguo 管理。
两个构建路径分别跑测试和 Debug 构建；没有修改 Release 发布逻辑。
公共 UI 兼容性、视觉效果尚需真实设备验证，稳定前不删除旧实现。

## 第二阶段公共核心
公共构建额外委托标准设置行、首页卡片、单组展开、关键词搜索、串行保存调度及 FeatureTrace 有界证据账本。复合设置、事务约束、原生面板、备份 schema、诊断文件存储路径及宿主 Hook 仍由原项目持有。所有转接只发生在生成源码树；原始源码和默认构建不变。
