package com.yagay.xhongguo.hooks

import android.content.Context
import com.yagay.xhongguo.ModuleSettingsStore

/** One subscription dispatcher for settings-driven native effects. */
internal object RuntimeSettingsEngine {
    fun configure(ctx:Context,prefs:RuntimeSettingsValues,settings:RuntimeFeatureSettings,
                  configured:Set<RuntimeSettingsDelta.Feature>,full:Boolean) {
        fun affected(feature:RuntimeSettingsDelta.Feature)=feature in configured
        if(affected(RuntimeSettingsDelta.Feature.CONTROLS)) {
            val selection=if(settings.master)com.yagay.xhongguo.PlayerControlPolicy.selected { prefs.getBoolean(it,false) }
                .filterNot { it.item==com.yagay.xhongguo.PlayerControlPolicy.Item.MALL_NAV }.toSet() else emptySet()
            SameProductHotspots.configure(settings.master,selection)
            PlayerControlCleaner.configure(selection.filterNot { it.item==com.yagay.xhongguo.PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS }.toSet())
        }
        if(affected(RuntimeSettingsDelta.Feature.DANMAKU_MENU))DanmakuMenuCleaner.configure(prefs,settings.master)
        if(affected(RuntimeSettingsDelta.Feature.VIDEO_MENU))
            VideoMenuCleaner.configure(if(settings.master)com.yagay.xhongguo.VideoMenuPolicy.selected { prefs.getBoolean(it,false) } else emptySet())
        if(affected(RuntimeSettingsDelta.Feature.PRESENTATION))
            PlaybackRuntimeConfig.apply(ctx,PlaybackRuntimeConfig.read(prefs),force=full)
        if(affected(RuntimeSettingsDelta.Feature.TIMELINE))
            PlayerTimelineOverlay.configure(prefs)
        if(affected(RuntimeSettingsDelta.Feature.EPISODE_LABEL))SeriesEpisodeLabel.configure(prefs)
        if(affected(RuntimeSettingsDelta.Feature.AUDIO))configureAudioFocus(ctx,prefs,settings.master)
        // Dedicated default-on cleanup for the requested build. Keep the old
        // ad_block provider key for compatibility, but use one new UI toggle.
        if(affected(RuntimeSettingsDelta.Feature.AD))
            AdCleanupSettings.configure(com.yagay.xhongguo.AdCleanupPolicy.selected { key,default->prefs.getBoolean(key,default) })
        if(affected(RuntimeSettingsDelta.Feature.MINE)) {
            val shortcutSelection = if (settings.master)
                com.yagay.xhongguo.MineMenuPolicy.shortcuts.filterKeys { key ->
                    val parentEnabled = if (key in com.yagay.xhongguo.AdCleanupPolicy.minePromotionKeys) settings.ads else settings.mineShortcuts
                    parentEnabled && prefs.getBoolean(key, ModuleSettingsStore.defaultBoolean(key))
                }.values.toSet() else emptySet()
            val drawerSelection = if (settings.master && prefs.getBoolean("hide_mine_drawer", true))
                com.yagay.xhongguo.MineMenuPolicy.drawer.filterKeys { prefs.getBoolean(it, ModuleSettingsStore.defaultBoolean(it)) }.values.toSet() else emptySet()
            NativeMineMenu.configure(shortcutSelection, drawerSelection, ctx.applicationContext)
            MineUiCleaner.configure(shortcutSelection, drawerSelection, AdCleanupSettings.enabled(settings.master,settings.ads,com.yagay.xhongguo.AdCleanupPolicy.Category.MINE))
        }
        if(affected(RuntimeSettingsDelta.Feature.QUALITY))
            NativePlaybackQuality.configure(settings.master,settings.maxQuality,prefs.getBoolean("quality_smooth",false),prefs.getBoolean("quality_balanced",false))
        if(affected(RuntimeSettingsDelta.Feature.SWIPE))
            NativeSwipePerformanceController.configure(settings.master,prefs.getBoolean(NativeSwipePerformanceController.KEY,false))


    }

    private fun configureAudioFocus(ctx:Context,p:RuntimeSettingsValues,master:Boolean) {
        AudioFocusCoordinator.configure(ctx, master,
            p.getBoolean("audio_focus_pause", ModuleSettingsStore.defaultBoolean("audio_focus_pause")),
            p.getBoolean("audio_call_pause", ModuleSettingsStore.defaultBoolean("audio_call_pause")),
            p.getBoolean("audio_focus_auto_resume", ModuleSettingsStore.defaultBoolean("audio_focus_auto_resume")),
            p.getBoolean("audio_call_auto_resume", ModuleSettingsStore.defaultBoolean("audio_call_auto_resume")),
            p.getBoolean("audio_focus_pause_duck", ModuleSettingsStore.defaultBoolean("audio_focus_pause_duck")),
            p.getBoolean("audio_external_pause", ModuleSettingsStore.defaultBoolean("audio_external_pause")),
            p.getBoolean("audio_external_auto_resume", ModuleSettingsStore.defaultBoolean("audio_external_auto_resume")),
            p.getInt(ModuleSettingsStore.EXTERNAL_RESUME_DELAY,1000).coerceIn(1000,10000))
    }

}
