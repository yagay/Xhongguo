package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.MainHook

/** Installs verified native feature contracts in their original dependency order.
 * Legacy registration and lifecycle ownership remain outside this entry point. */
internal object NativeFeatureInstaller {
    fun refreshDiscoveredPresentation(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE)return
        if(!NativeRuntimeProfile.reference(loader))NativeHostContractResolver.installObserver(module,loader,audit)
        NativeVideoHostBridge.install(module,loader,pkg,version,audit)
        PageMiniPresentation.install(loader,pkg)
        NativeHostContractResolver.installDiscoveredNormalObserver(module,loader,audit)
        NativeSeriesPageContract.observeDiscoveredListener(module,loader,audit)
        SameProductHotspots.install(module,loader,audit)
        if(!NativeRuntimeProfile.reference(loader)) {
            InAppPlaybackContinuity.installDiscoveredMainDrawer(module,loader,audit)
            InAppPlaybackContinuity.installDiscoveredVisibility(module,loader,audit)
        }
        InAppPlaybackContinuity.refreshDiscoveredSurfaceContract(module,loader,audit,version)
    }
    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,
                audit:HookBindingAudit,front:()->Activity?,publish:(Any,String,Activity?)->Unit,
                settingsEnabled:()->Boolean,openSettings:()->Unit):Boolean {
        if(pkg==TargetNames.CN_PACKAGE)NativeTimelineContract.install(module,loader,audit)
        if(pkg==TargetNames.CN_PACKAGE) {
            NativeRightControls.install(module,loader,audit)
            MediaMetadataRepository.install(module,loader,version,audit)
            // Read-only evidence for future host migration. Do not add a
            // second observer to the already verified 74232 transaction.
            if(!NativeRuntimeProfile.reference(loader))NativeHostContractResolver.installObserver(module,loader,audit)
        }
        InAppPlaybackContinuity.installNativeEntry(module, loader, pkg, version, audit, publish)
        InAppPlaybackContinuity.install(module, loader, pkg, version, audit, front)
        NativeVideoHostBridge.install(module,loader,pkg,version,audit)
        PageMiniPresentation.install(loader,pkg)
        NativeSeriesMiniBridge.install(module, loader, pkg, version, audit, publish)
        NativeMineMenu.install(module, loader, pkg, audit)
        DanmakuMenuCleaner.install(module,loader,pkg,version,audit)
        return VideoMenuCleaner.install(module,loader,pkg,version,audit,settingsEnabled,openSettings)
    }
}
