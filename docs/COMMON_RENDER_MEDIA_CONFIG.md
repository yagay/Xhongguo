# Common rendering, media and configuration 0.1.22

Independent Source/AAR now compile 21 additional host-independent source files from YCommon instead of their original copies. Original implementations remain for Legacy and old Common builds. Frame diagnostics, typed configuration mirror/revision and release manifest field validation are adapted to the shared implementations. Specific native surface/quality ports, episode discovery, metadata selection, menu packing and APK download/install remain host-owned. Runtime verification is separate.

- com/yagay/xhongguo/hooks/cleanup/controls/PauseControlRestoreCore.kt
- com/yagay/xhongguo/hooks/cleanup/mutation/ViewLayoutMutation.kt
- com/yagay/xhongguo/hooks/diagnostics/NavigationFrameDiagnostics.kt
- com/yagay/xhongguo/hooks/diagnostics/SwipeDiagnosticBudget.kt
- com/yagay/xhongguo/hooks/media/LatestMediaPublication.kt
- com/yagay/xhongguo/hooks/media/MediaPresentationCore.kt
- com/yagay/xhongguo/hooks/media/MediaTimelineProjection.kt
- com/yagay/xhongguo/hooks/playback/episode/EpisodeNavigationTransaction.kt
- com/yagay/xhongguo/hooks/presentation/DisplayLeaseCore.kt
- com/yagay/xhongguo/hooks/presentation/background/BackgroundRecoveryBudget.kt
- com/yagay/xhongguo/hooks/presentation/render/FixedHostGeometry.kt
- com/yagay/xhongguo/hooks/presentation/render/ManagerHostLeaseCore.kt
- com/yagay/xhongguo/hooks/presentation/render/ManagerRetirementCore.kt
- com/yagay/xhongguo/hooks/presentation/render/NativeHostBindRevision.kt
- com/yagay/xhongguo/hooks/presentation/render/RenderBaselineIdentity.kt
- com/yagay/xhongguo/hooks/presentation/render/ReversibleSurfaceLease.kt
- com/yagay/xhongguo/hooks/presentation/render/SurfaceRestorationCore.kt
- com/yagay/xhongguo/hooks/quality/QualityBindingCore.kt
- com/yagay/xhongguo/hooks/quality/QualityHookGate.kt
- com/yagay/xhongguo/hooks/quality/QualityPolicyCore.kt
- com/yagay/xhongguo/hooks/timeline/TimelineLayoutEngine.kt
