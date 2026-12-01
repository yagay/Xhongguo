package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.MainHook

/** Installs verified native feature contracts in their original dependency order.
 * Legacy registration and lifecycle ownership remain outside this entry point. */
internal object NativeFeatureInstaller {
    /** Startup and discovery share exact role definitions; each owns its retry policy. */
    private fun presentationPort(id:String,module:MainHook,loader:ClassLoader,pkg:String,version:String?,
                                 audit:HookBindingAudit,port:(String,()->Boolean,()->Unit)->Unit) {
        when(id) {
            "right-controls"->port("native-install:right-controls",{ audit.count("right-control-manager")>0 }) { NativeRightControls.install(module,loader,audit) }
            "host-observe"->port("native-install:host-observe",{ audit.count("dynamic-native-host-observe")>0 }) { NativeHostContractResolver.installObserver(module,loader,audit) }
            "render-host"->port("native-install:render-host",{ NativeVideoHostBridge.available() }) { NativeVideoHostBridge.install(module,loader,pkg,version,audit) }
            "page-mini"->port("native-install:page-mini",{ PageMiniPresentation.bindingReady() }) { PageMiniPresentation.install(loader,pkg) }
            else->error("Unknown presentation role: "+id)
        }
    }
    fun refreshDiscoveredPresentation(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE)return
        val batch=DiscoveredFeaturePublication(audit) { id,error ->
            com.yagay.xhongguo.FeatureTrace.route(id,com.yagay.xhongguo.FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
        }
        presentationPort("right-controls",module,loader,pkg,version,audit,batch::port)
        presentationPort("host-observe",module,loader,pkg,version,audit,batch::port)
        presentationPort("render-host",module,loader,pkg,version,audit,batch::port)
        presentationPort("page-mini",module,loader,pkg,version,audit,batch::port)
        batch.port("native-install:normal-observe",{ audit.count("dynamic-normal-host-observe")>0 }) { NativeHostContractResolver.installDiscoveredNormalObserver(module,loader,audit) }
        batch.port("native-install:series-page",{ audit.count("native-series-page-listener")>0 }) { NativeSeriesPageContract.observeDiscoveredListener(module,loader,audit) }
        batch.port("native-install:product-hotspots",{ audit.count("same-product-entrance-recycle")>0 && audit.count("same-product-entrance-host")>0 }) { SameProductHotspots.install(module,loader,audit) }
        run {
            batch.port("native-install:main-drawer",{ audit.count("continuity-main-drawer-open")>0 && audit.count("continuity-main-drawer-close")>0 }) { InAppPlaybackContinuity.installDiscoveredMainDrawer(module,loader,audit) }
            batch.port("native-install:continuity-visibility",{ audit.count("visibility-outer-series-selected")>0 }) { InAppPlaybackContinuity.installDiscoveredVisibility(module,loader,audit) }
        }
        batch.port("native-install:surface-contract",{ audit.count("continuity-dynamic-wrapper-pause")>0 }) { InAppPlaybackContinuity.refreshDiscoveredSurfaceContract(module,loader,audit,version) }
        batch.finish()
    }
    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,
                audit:HookBindingAudit,front:()->Activity?,publish:(Any,String,Activity?)->Unit,
                startup:StartupHookPorts,settingsEnabled:()->Boolean,openSettings:()->Unit,menuBound:()->Unit) {
        if(pkg==TargetNames.CN_PACKAGE)startup.port("native-install:timeline",{ audit.count("timeline.contract")>0 && audit.count("timeline.measure")>0 }) { NativeTimelineContract.install(module,loader,audit) }
        if(pkg==TargetNames.CN_PACKAGE) {
            presentationPort("right-controls",module,loader,pkg,version,audit,startup::port)
            startup.port("native-install:metadata",{ audit.count("media-native-render-model")>0 && audit.count("media-native-model-change")>0 }) { MediaMetadataRepository.install(module,loader,version,audit) }
            // Read-only identity observation shares the physical dispatcher
            // with the presentation observer on both audited families.
            presentationPort("host-observe",module,loader,pkg,version,audit,startup::port)
        }
        startup.port("native-install:feed-entry",{ InAppPlaybackContinuity.entryBindingReady() }) { InAppPlaybackContinuity.installNativeEntry(module, loader, pkg, version, audit, publish) }
        startup.port("native-install:continuity",{ audit.count("continuity-dynamic-wrapper-pause")>0 }) { InAppPlaybackContinuity.install(module, loader, pkg, version, audit, front) }
        presentationPort("render-host",module,loader,pkg,version,audit,startup::port)
        presentationPort("page-mini",module,loader,pkg,version,audit,startup::port)
        startup.port("native-install:series-mini",{ NativeSeriesMiniBridge.bindingReady() }) { NativeSeriesMiniBridge.install(module, loader, pkg, version, audit, publish) }
        startup.port("native-install:mine",{ NativeMineMenu.drawerReady(loader) }) { NativeMineMenu.install(module, loader, pkg, audit) }
        startup.port("native-install:danmaku",{ DanmakuMenuCleaner.installed() }) { DanmakuMenuCleaner.install(module,loader,pkg,version,audit) }
        startup.port("native-install:video-menu",{ VideoMenuCleaner.nativeCaptureInstalled() }) {
            if(VideoMenuCleaner.nativeCaptureInstalled() ||
                VideoMenuCleaner.install(module,loader,pkg,version,audit,settingsEnabled,openSettings))menuBound()
        }
    }
}
