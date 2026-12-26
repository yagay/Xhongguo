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
    fun refreshDiscoveredPresentation(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit,
                                      batch:DiscoveredFeaturePublication) {
        if(pkg!=TargetNames.CN_PACKAGE)return
        presentationPort("right-controls",module,loader,pkg,version,audit,batch::port)
        presentationPort("host-observe",module,loader,pkg,version,audit,batch::port)
        presentationPort("render-host",module,loader,pkg,version,audit,batch::port)
        if(NativeRendererGeometry.resolve(loader)!=null)
            batch.port("native-install:video-fill",{ VideoFillController.ready(loader) }) { VideoFillController.install(module,loader,audit) }
        presentationPort("page-mini",module,loader,pkg,version,audit,batch::port)
        batch.port("native-install:normal-observe",{ audit.count("dynamic-normal-host-observe")>0 }) { NativeHostContractResolver.installDiscoveredNormalObserver(module,loader,audit) }
        batch.port("native-install:series-page",{ audit.count("native-series-page-listener")>0 }) { NativeSeriesPageContract.observeDiscoveredListener(module,loader,audit) }
        batch.port("native-install:product-hotspots",{ audit.count("same-product-entrance-recycle")>0 && audit.count("same-product-entrance-host")>0 }) { SameProductHotspots.install(module,loader,audit) }
        run {
            batch.port("native-install:main-drawer",{ audit.count("continuity-main-drawer-open")>0 && audit.count("continuity-main-drawer-close")>0 }) { InAppPlaybackContinuity.installDiscoveredMainDrawer(module,loader,audit) }
            batch.port("native-install:continuity-visibility",{ audit.count("visibility-outer-series-selected")>0 }) { InAppPlaybackContinuity.installDiscoveredVisibility(module,loader,audit) }
        }
        batch.port("native-install:surface-contract",{ audit.count("continuity-dynamic-wrapper-pause")>0 }) { InAppPlaybackContinuity.refreshDiscoveredSurfaceContract(module,loader,audit,version) }
    }
    /** Shared startup and DEX role definitions; dynamic-only roles remain separate. */
    internal class SharedPorts(private val module:MainHook,private val loader:ClassLoader,
        private val pkg:String,private val version:String?,private val audit:HookBindingAudit,
        private val publish:(Any,String,Activity?)->Unit,private val settingsEnabled:()->Boolean,
        private val openSettings:()->Unit,private val context:()->android.content.Context?,private val menuBound:()->Unit) {
        fun register(id:String,port:(String,()->Boolean,()->Unit)->Unit) {
            val key="native-install:"+id
            when(id) {
                "timeline"->port(key,{ audit.allRegistered("timeline.contract","timeline.measure") }) {
                    NativeTimelineContract.install(module,loader,audit)
                }
                "metadata"->port(key,{ audit.allRegistered("media-native-render-model","media-native-model-change") }) {
                    MediaMetadataRepository.install(module,loader,version,audit)
                }
                "feed-entry"->port(key,{ InAppPlaybackContinuity.entryBindingReady() }) {
                    InAppPlaybackContinuity.installNativeEntry(module,loader,pkg,version,audit,publish)
                }
                "series-mini"->port(key,{ NativeSeriesMiniBridge.bindingReady() }) {
                    NativeSeriesMiniBridge.install(module,loader,pkg,version,audit,publish)
                }
                "mine"->port(key,{ NativeMineMenu.drawerReady(loader) }) {
                    NativeMineMenu.install(module,loader,pkg,audit)
                }
                "video-menu"->port(key,{ VideoMenuCleaner.nativeCaptureInstalled() }) {
                    if(VideoMenuCleaner.nativeCaptureInstalled() ||
                        VideoMenuCleaner.install(module,loader,pkg,version,audit,settingsEnabled,openSettings,context))menuBound()
                }
                else->error("Unknown shared native role: "+id)
            }
        }
    }

    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,
                audit:HookBindingAudit,front:()->Activity?,startup:StartupHookPorts,shared:SharedPorts) {
        if(pkg==TargetNames.CN_PACKAGE) {
            shared.register("timeline",startup::port)
            presentationPort("right-controls",module,loader,pkg,version,audit,startup::port)
            shared.register("metadata",startup::port)
            presentationPort("host-observe",module,loader,pkg,version,audit,startup::port)
        }
        shared.register("feed-entry",startup::port)
        startup.port("native-install:continuity",{ audit.count("continuity-dynamic-wrapper-pause")>0 }) { InAppPlaybackContinuity.install(module, loader, pkg, version, audit, front) }
        presentationPort("render-host",module,loader,pkg,version,audit,startup::port)
        presentationPort("page-mini",module,loader,pkg,version,audit,startup::port)
        shared.register("series-mini",startup::port)
        startup.port("native-install:mine-large-banner",
            { NativeHookRegistrar.registered("mine-kmp-large-banner") }) {
            MineUiCleaner.install(loader,NativeHookRegistrar(module,audit))
        }
        shared.register("mine",startup::port)
        startup.port("native-install:danmaku",{ DanmakuMenuCleaner.installed() }) { DanmakuMenuCleaner.install(module,loader,pkg,version,audit) }
        shared.register("video-menu",startup::port)
    }
}
