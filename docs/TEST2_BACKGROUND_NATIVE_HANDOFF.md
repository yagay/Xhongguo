# test2：后台刷剧进入全集实验记录

## 范围
此分支从 rewrite 创建，保留官方原生播放器交接流程；目前不拦截 Activity 启动、不屏蔽原生暂停、不直接调用未验证的 playNextEpisode。仅增加关键路径只读诊断。

## 已从 rewrite 源码确认
- `InAppPlaybackContinuity.installNativeEntry` 注册原生入口、共享缓存、暂停和恢复四处 Hook。
- 入口 Hook 在原生调用前保存当前 engine，执行 `chain.proceed()` 后记录是否经过共享缓存及 engine 是否保持一致。
- 共享缓存 Hook 仅在 key 为 `share_current_player` 时标记已观察到共享流程。
- 原生 adapter 暂停 Hook 仍调用 `chain.proceed()`，因此暂停未被屏蔽。
- 共享恢复 Hook 在返回 true 时尝试 `NativePlaybackSession.confirmSharedOwner`。
- `BackgroundSeriesTransitionGuard` 对 `ShortSeriesActivity` 采取无动画、窗口遮罩及退后台策略，并非阻止系统启动前台任务。
- `EpisodeNavigator` 依赖全集 Activity 的原生 ViewPager/RecyclerView 和匹配的剧集数据模型，不能直接视为无 Activity 的切集接口。

## test2 新增日志
- `test2-handoff entry`：入口时是否已确认后台、Activity、原 engine identity。
- `原生全集入口结束 ... test2Hidden ... elapsedMs`：交接入口持续时间、是否走共享缓存及 engine 是否相同。
- `放行原生全集入口主动暂停 ... test2OldEngine ... test2Playing`：暂停时旧 engine 是否仍在播放。
- 现有 `原生共享恢复 ... adopted`：观察新 owner 是否接管。

## 待实机验证
1. 后台自动切集时，entry 是否发生在任务不可见之后。
2. share-cache 是否先于 adapter-pause，恢复是否发生在 pause 后。
3. 恢复成功时新旧 engine 是否同一实例，是否出现先暂停后恢复。
4. 返回前台时视频画面、当前 VID、媒体通知是否一致。
5. 若未发生恢复，判断是官方 Activity 生命周期条件不满足，还是播放器缓存未交接。

## 安全边界
本轮不宣称已证实 7.4.9.32 的完整方法体调用链；DEX 字符串命中不是调用关系证据。未验证原生切集入口前不直接调用它，以免播放中断或视频身份错乱。

## 官方 7.4.9.32 DEX 方法表复核（2026-12-15）
使用 APK 内 classes5.dex / classes9.dex / classes19.dex 的 string_ids、type_ids、proto_ids、method_ids 解析方法所属类和签名，未将普通字符串误判为方法。
- classes5.dex：`Lcom/dragon/read/component/shortvideo/api/ShortSeriesApi;->openShortSeriesActivityForResult(Lcom/dragon/read/component/shortvideo/api/model/ShortSeriesLaunchArgs;)V`。
- classes5.dex：`Lcom/dragon/read/component/shortvideo/saas/ShortSeriesImpl;->openShortSeriesActivityForResult(Lcom/dragon/read/component/shortvideo/api/model/ShortSeriesLaunchArgs;)V`。
- classes5.dex：`Lcom/dragon/read/component/shortvideo/saas/ShortSeriesImpl;->openShortSeriesActivityForResultWithVideoData(Lcom/dragon/read/component/shortvideo/api/model/ShortSeriesLaunchArgs;Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;)V`。
- classes19.dex：`Lcom/dragon/read/component/shortvideo/impl/ResolutionManager;->openShortSeriesActivityForResult(Lcom/dragon/read/component/shortvideo/api/model/ShortSeriesLaunchArgs;)V`。
- classes9.dex：`playNextEpisode` 仅为字符串命中；该 DEX 的 method_ids 中没有同名方法，不能作为直接 Hook 的依据。
- `share_current_player` 位于 classes5.dex 字符串表，但仍需分析指令调用点，才能确定其生产者和消费者。

**结论：** 现阶段不应凭 `playNextEpisode` 字符串调用不存在的已知方法，也不应直接取消官方全集 Activity 启动；后续必须先建立 DEX code-item 调用链证据。
