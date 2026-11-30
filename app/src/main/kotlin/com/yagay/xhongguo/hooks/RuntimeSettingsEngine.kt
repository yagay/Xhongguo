package com.yagay.xhongguo.hooks

import android.content.Context
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.FeatureTrace

/** One subscription dispatcher for settings-driven native effects. */
internal object RuntimeSettingsEngine {
    private val execution=SettingsExecutionCore(RuntimeSettingsDelta.Feature.entries.toList(),
        mapOf(RuntimeSettingsDelta.Feature.MINE to setOf(RuntimeSettingsDelta.Feature.AD)))
    fun hasPending()=execution.hasPending()
    fun configure(ctx:Context,prefs:RuntimeSettingsValues,settings:RuntimeFeatureSettings,
                  configured:Set<RuntimeSettingsDelta.Feature>,full:Boolean) {
        execution.apply(configured,{ feature->
            when(feature) {
            RuntimeSettingsDelta.Feature.CONTROLS -> {
            val selection=if(settings.master)com.yagay.xhongguo.PlayerControlPolicy.selected { prefs.getBoolean(it,false) }
                .filterNot { it.item==com.yagay.xhongguo.PlayerControlPolicy.Item.MALL_NAV }.toSet() else emptySet()
            SameProductHotspots.configure(settings.master,selection)
            PlayerControlCleaner.configure(selection.filterNot { it.item==com.yagay.xhongguo.PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS }.toSet())
        }
        RuntimeSettingsDelta.Feature.DANMAKU_MENU ->DanmakuMenuCleaner.configure(prefs,settings.master)
        RuntimeSettingsDelta.Feature.VIDEO_MENU ->
            VideoMenuCleaner.configure(if(settings.master)com.yagay.xhongguo.VideoMenuPolicy.selected { prefs.getBoolean(it,false) } else emptySet())
        RuntimeSettingsDelta.Feature.PRESENTATION ->
            PlaybackRuntimeConfig.apply(ctx,PlaybackRuntimeConfig.read(prefs),force=full)
        RuntimeSettingsDelta.Feature.TIMELINE ->
            PlayerTimelineOverlay.configure(prefs)
        RuntimeSettingsDelta.Feature.EPISODE_LABEL ->SeriesEpisodeLabel.configure(prefs)
        RuntimeSettingsDelta.Feature.AUDIO ->configureAudioFocus(ctx,prefs,settings.master)
        // Dedicated default-on cleanup for the requested build. Keep the old
        // ad_block provider key for compatibility, but use one new UI toggle.
        RuntimeSettingsDelta.Feature.AD -> {
            AdCleanupSettings.configure(com.yagay.xhongguo.AdCleanupPolicy.selected { key,default->prefs.getBoolean(key,default) })
            NativeAdLayerViews.applySettings { category -> AdCleanupSettings.enabled(settings.master,settings.ads,category) }
        }
        RuntimeSettingsDelta.Feature.MINE -> {
            val shortcutSelection = if (settings.master)
                com.yagay.xhongguo.MineMenuPolicy.shortcuts.filterKeys { key ->
                    val parentEnabled = if (key in com.yagay.xhongguo.AdCleanupPolicy.minePromotionKeys) settings.ads else settings.mineShortcuts
                    parentEnabled && prefs.getBoolean(key)
                }.values.toSet() else emptySet()
            val drawerSelection = if (settings.master && prefs.getBoolean("hide_mine_drawer"))
                com.yagay.xhongguo.MineMenuPolicy.drawer.filterKeys { prefs.getBoolean(it, ModuleSettingsStore.defaultBoolean(it)) }.values.toSet() else emptySet()
            NativeMineMenu.bindContext(ctx.applicationContext)
            MineUiCleaner.configure(shortcutSelection, drawerSelection, AdCleanupSettings.enabled(settings.master,settings.ads,com.yagay.xhongguo.AdCleanupPolicy.Category.MINE))
        }
        RuntimeSettingsDelta.Feature.QUALITY ->
            NativePlaybackQuality.configure(settings.master,settings.maxQuality,prefs.getBoolean("quality_smooth"),prefs.getBoolean("quality_balanced"))
        RuntimeSettingsDelta.Feature.SWIPE ->
            NativeSwipePerformanceController.configure(settings.master,prefs.getBoolean(NativeSwipePerformanceController.KEY))
            }
        },{ feature,error ->
            FeatureTrace.route("runtime-settings:"+feature.name,FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
        })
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
