package com.yagay.xhongguo.hooks

import android.content.Context
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.SurfaceAllowlist
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.VideoMenuPolicy

/** One subscription dispatcher for settings-driven native effects. */
internal object RuntimeSettingsEngine {
    private sealed interface Route {
        data class Feature(val value:RuntimeSettingsDelta.Feature):Route
        data class Playback(val value:PlaybackRuntimeConfig.Port):Route
        data class Reconcile(val value:RuntimeSettingsDelta.Group):Route
    }
    private val reconciliation=RuntimeSettingsReconciliation()
    private var seeded=false
    private val order=buildList<Route> {
        for(feature in RuntimeSettingsDelta.Feature.entries) {
            if(feature==RuntimeSettingsDelta.Feature.PRESENTATION)
                PlaybackRuntimeConfig.Port.entries.forEach { add(Route.Playback(it)) }
            else add(Route.Feature(feature))
        }
        reconciliation.order.forEach { add(Route.Reconcile(it)) }
    }
    private val execution=SettingsExecutionCore(order,mapOf<Route,Set<Route>>(
        Route.Feature(RuntimeSettingsDelta.Feature.MINE) to setOf(Route.Feature(RuntimeSettingsDelta.Feature.AD)),
        Route.Playback(PlaybackRuntimeConfig.Port.PAGE_DISPLAY) to setOf(Route.Playback(PlaybackRuntimeConfig.Port.CONTINUITY)),
        Route.Playback(PlaybackRuntimeConfig.Port.MANAGER_DISPLAY) to setOf(Route.Playback(PlaybackRuntimeConfig.Port.CONTINUITY)),
        Route.Reconcile(RuntimeSettingsDelta.Group.CLEANUP) to setOf(
            Route.Feature(RuntimeSettingsDelta.Feature.CONTROLS),Route.Feature(RuntimeSettingsDelta.Feature.AD),
            Route.Feature(RuntimeSettingsDelta.Feature.MINE),Route.Feature(RuntimeSettingsDelta.Feature.TIMELINE)),
        Route.Reconcile(RuntimeSettingsDelta.Group.QUALITY) to setOf(Route.Feature(RuntimeSettingsDelta.Feature.QUALITY))
    ))
    fun hasPending()=execution.hasPending()
    fun apply(ctx:Context,prefs:RuntimeSettingsValues,settings:RuntimeFeatureSettings,
              snapshot:Map<String,*>,configured:Set<RuntimeSettingsDelta.Feature>,full:Boolean,
              reconcileInitial:Boolean,reconcile:(RuntimeSettingsDelta.Group,Map<String,*>?,Set<String>)->Unit) {
        val requested=linkedSetOf<Route>()
        for(feature in configured) {
            if(feature==RuntimeSettingsDelta.Feature.PRESENTATION)
                PlaybackRuntimeConfig.prepare(PlaybackRuntimeConfig.read(prefs),full).forEach { requested.add(Route.Playback(it)) }
            else requested.add(Route.Feature(feature))
        }
        val first=!seeded
        if(first) { reconciliation.seed(snapshot);seeded=true }
        val force=first && reconcileInitial
        if(!first || reconcileInitial)
            reconciliation.requested(snapshot,force).forEach { requested.add(Route.Reconcile(it)) }
        val playback=PlaybackRuntimeConfig.current()
        execution.apply(requested,{ route->
            when(route) {
                is Route.Feature->configureFeature(ctx,prefs,settings,route.value)
                is Route.Playback->PlaybackRuntimeConfig.applyPort(ctx,playback,route.value)
                is Route.Reconcile->reconciliation.execute(route.value,snapshot,force,reconcile)
            }
        },{ route,error->
            val id=when(route) {
                is Route.Feature->"runtime-settings:"+route.value.name
                is Route.Playback->"playback-config:"+route.value.name
                is Route.Reconcile->"runtime-reconcile:"+route.value.name
            }
            FeatureTrace.route(id,FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
        })
    }
    private fun configureFeature(ctx:Context,prefs:RuntimeSettingsValues,settings:RuntimeFeatureSettings,
                                 feature:RuntimeSettingsDelta.Feature) {
        when(feature) {
            RuntimeSettingsDelta.Feature.CONTROLS -> {
            val ordinary=if(settings.master)com.yagay.xhongguo.PlayerControlPolicy.selected(prefs.navigationEnabled()) { prefs.getBoolean(it,false) }
                .filterNot { it.item in setOf(com.yagay.xhongguo.PlayerControlPolicy.Item.MALL_NAV,com.yagay.xhongguo.PlayerControlPolicy.Item.RED_DOT) || it.key in HomeTopTabPolicy.keys }.toSet() else emptySet()
            val optIn=if(!settings.master)emptySet() else SurfaceAllowlist.Region.entries.filter { prefs.getBoolean(it.mode,false) }.toSet()
            val supported=PlayerControlPolicy.options.filter { option->
                SurfaceAllowlist.region(SurfaceAllowlist.key(option.key)) in setOf(SurfaceAllowlist.Region.RIGHT,SurfaceAllowlist.Region.EXTRAS)
            }
            val override=supported.filter { SurfaceAllowlist.region(SurfaceAllowlist.key(it.key)) in optIn }
            val selection=(ordinary-override.toSet())+override.filterNot { prefs.getBoolean(SurfaceAllowlist.key(it.key),false) }
            NativeHomePagerFilter.settingsChanged()
            NativeHomeHeaderCleaner.configure(selection.any { it.key==NativeHomeHeaderCleaner.MENU_KEY },selection.any { it.key==NativeHomeHeaderCleaner.SEARCH_KEY })
            NativeBottomTabCleaner.configure(NativeBottomTabCleaner.initialSelection(prefs,settings.master),settings.restorePause,
                SurfaceAllowlist.Region.BOTTOM in optIn)
            NativeComposeCatalog.configure(settings.restorePause)
            SameProductHotspots.configure(settings.master,selection)
            PlayerGuideCleaner.configure(settings.master,selection)
            PlayerControlCleaner.configure(selection.filterNot { it.item in setOf(com.yagay.xhongguo.PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS,
                com.yagay.xhongguo.PlayerControlPolicy.Item.GUIDE_BUBBLES,com.yagay.xhongguo.PlayerControlPolicy.Item.MENU,
                com.yagay.xhongguo.PlayerControlPolicy.Item.SEARCH) || it.key in NativeBottomTabCleaner.keys }.toSet())
        }
        RuntimeSettingsDelta.Feature.DANMAKU_MENU ->DanmakuMenuCleaner.configure(prefs,settings.master)
        RuntimeSettingsDelta.Feature.VIDEO_MENU -> {
            val allow=settings.master && prefs.getBoolean(VideoMenuPolicy.ALLOWLIST,false)
            val selected=when {
                !settings.master -> emptySet()
                allow -> VideoMenuPolicy.items.keys.filterTo(linkedSetOf()) { prefs.getBoolean(SurfaceAllowlist.key(VideoMenuPolicy.key(it)),false) }
                else -> VideoMenuPolicy.selected { prefs.getBoolean(it,false) }
            }
            VideoMenuCleaner.configure(selected,allow)
        }
        RuntimeSettingsDelta.Feature.PRESENTATION -> Unit // expanded into playback ports
        RuntimeSettingsDelta.Feature.TIMELINE ->
            PlayerTimelineOverlay.configure(prefs)
        RuntimeSettingsDelta.Feature.EPISODE_LABEL ->SeriesEpisodeLabel.configure(prefs)
        RuntimeSettingsDelta.Feature.AUDIO ->configureAudioFocus(ctx,prefs,settings.master)
        // Dedicated default-on cleanup for the requested build. Keep the old
        // ad_block provider key for compatibility, but use one new UI toggle.
        RuntimeSettingsDelta.Feature.AD -> {
            FeedRules.configure(prefs)
            AdCleanupSettings.configure(com.yagay.xhongguo.AdCleanupPolicy.selected { key,default->prefs.getBoolean(key,default) })
            NativeAdLayerViews.applySettings { category -> AdCleanupSettings.enabled(settings.master,settings.ads,category) }
        }
        RuntimeSettingsDelta.Feature.MINE -> {
            val policy=com.yagay.xhongguo.MineMenuPolicy
            val shortcutSelection = if (settings.master)policy.shortcutSelection(prefs.keys) { key->
                val parentEnabled=if(key in com.yagay.xhongguo.AdCleanupPolicy.minePromotionKeys)settings.ads else settings.mineShortcuts
                parentEnabled && prefs.getBoolean(key)
            } else emptySet()
            val drawerSelection=policy.drawerSelection(prefs.keys) { key->prefs.getBoolean(key,ModuleSettingsStore.defaultBoolean(key)) }
            val drawerEnabled=settings.master && prefs.getBoolean("hide_mine_drawer")
            val shortcutAllow=settings.master && prefs.getBoolean(SurfaceAllowlist.Region.SHORTCUTS.mode,false)
            val drawerAllow=settings.master && prefs.getBoolean(SurfaceAllowlist.Region.DRAWER.mode,false)
            val savedAllowKeys=prefs.keys.filter { it.startsWith(SurfaceAllowlist.PREFIX) }.map(SurfaceAllowlist::legacy).toSet()
            val visibleShortcuts=if(shortcutAllow)policy.shortcutSelection(savedAllowKeys) { key->prefs.getBoolean(SurfaceAllowlist.key(key),false) } else emptySet()
            val visibleDrawer=if(drawerAllow)policy.drawerSelection(savedAllowKeys) { key->prefs.getBoolean(SurfaceAllowlist.key(key),false) } else null
            NativeMineMenu.bindContext(ctx.applicationContext)
            MineUiCleaner.configure(shortcutSelection,if(drawerEnabled)drawerSelection.selected else emptySet(),
                AdCleanupSettings.enabled(settings.master,settings.ads,com.yagay.xhongguo.AdCleanupPolicy.Category.MINE),
                visibleDrawer?.configuredIds ?: drawerSelection.configuredIds,
                if(shortcutAllow)visibleShortcuts else null,visibleDrawer?.selected)
        }
        RuntimeSettingsDelta.Feature.QUALITY ->
            NativePlaybackQuality.configure(settings.master,settings.maxQuality,prefs.getBoolean("quality_smooth"),prefs.getBoolean("quality_balanced"))
        RuntimeSettingsDelta.Feature.SWIPE ->
            NativeSwipePerformanceController.configure(settings.master,prefs.getBoolean(NativeSwipePerformanceController.KEY))
            }
    }

    private fun configureAudioFocus(ctx:Context,p:RuntimeSettingsValues,master:Boolean) {
        AudioFocusCoordinator.configure(ctx, master,
            p.getBoolean("audio_focus_pause"),
            p.getBoolean("audio_call_pause"),
            p.getBoolean("audio_focus_auto_resume"),
            p.getBoolean("audio_call_auto_resume"),
            p.getBoolean("audio_focus_pause_duck"),
            p.getBoolean("audio_external_pause"),
            p.getBoolean("audio_external_auto_resume"),
            p.normalizedInt(ModuleSettingsStore.EXTERNAL_RESUME_DELAY))
    }

}
