# Common Hook core migration 0.1.16

Independent builds remove 20 original implementation files from their generated overlay and obtain the public implementations from the pinned common-hook library. Source/AAR share identical implementations. Three definitions in mixed host files are removed by exact overlay anchors. Legacy and old Common builds continue compiling the original sources. Historical namespace is intentionally retained to preserve nested-type ABI and existing tests; no redfruit SDK types are used by these extracted cores. Native contracts, LSPosed registration/repair policy, Android media publisher and host feature ports remain native pending explicit integration. Migration does not imply device verification.

- com/yagay/xhongguo/hooks/audio/NativeFocusOwnershipCore.kt
- com/yagay/xhongguo/hooks/audio/RecoveryCommandReservation.kt
- com/yagay/xhongguo/hooks/cleanup/mutation/OwnedPropertyLedger.kt
- com/yagay/xhongguo/hooks/cleanup/mutation/VisibilityLedger.kt
- com/yagay/xhongguo/hooks/cleanup/mutation/VisibilityRestoreQueue.kt
- com/yagay/xhongguo/hooks/core/ClassMemberIndex.kt
- com/yagay/xhongguo/hooks/core/EpochTaskGroup.kt
- com/yagay/xhongguo/hooks/core/TypedFieldPath.kt
- com/yagay/xhongguo/hooks/core/WeakNativeRegistry.kt
- com/yagay/xhongguo/hooks/hook/NativeObserverPipeline.kt
- com/yagay/xhongguo/hooks/host/lifecycle/ActivityLifecycleCore.kt
- com/yagay/xhongguo/hooks/media/ObservedMetadataCache.kt
- com/yagay/xhongguo/hooks/media/PublicationRevision.kt
- com/yagay/xhongguo/hooks/playback/NativeHolderStateCore.kt
- com/yagay/xhongguo/hooks/playback/PlaybackEventRouter.kt
- com/yagay/xhongguo/hooks/playback/PlaybackStateCore.kt
- com/yagay/xhongguo/hooks/presentation/PresentationEpoch.kt
- com/yagay/xhongguo/hooks/quality/QualityCorrectionBudget.kt
- com/yagay/xhongguo/hooks/runtime/OptionalWorkLoop.kt
- com/yagay/xhongguo/hooks/runtime/SettingsExecutionCore.kt
