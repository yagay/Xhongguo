package com.yagay.xhongguo.hooks

/** Post-configuration reconciliation groups. Unknown keys request a full
 * reconciliation rather than silently missing a compatibility feature. */
internal object RuntimeSettingsDelta {
    enum class Group { CLEANUP, PRESENTATION, QUALITY, SPEED, WINDOW, NOTIFICATION, OTHER }
    /** Configure subscriptions share this definition with reconciliation.
     * Keys remain persisted as before; no backup or preference migration. */
    enum class Feature(val patterns:List<String>) {
        CONTROLS(listOf("player_controls_custom","player_control_*")),
        DANMAKU_MENU(listOf("danmaku_click_menu_*")),
        VIDEO_MENU(listOf("hide_video_menu_items","video_menu_hide_*")),
        PRESENTATION(listOf("in_app_*","mini_*","continuity_*","system_media_playback")),
        TIMELINE(listOf("timeline_*","player_controls_custom","player_control_*","progress_off","restore_controls_pause")),
        EPISODE_LABEL(listOf("series_current_episode_label")),
        AUDIO(listOf("audio_*","system_media_playback")),
        AD(listOf("hide_all_ads","ad_*")),
        MINE(listOf("mine_*","hide_mine_shortcuts","hide_mine_drawer","hide_all_ads","ad_*")),
        QUALITY(listOf("max_quality","quality_*")),
        SWIPE(listOf("native_swipe_delayed_release"));
        fun affected(key:String)=patterns.any { pattern->
            if(pattern.endsWith("*"))key.startsWith(pattern.dropLast(1)) else key==pattern
        }
        fun affected(keys:Set<String>)=keys.any { affected(it) }
    }
    fun configure(keys:Set<String>,full:Boolean):Set<Feature> =
        if(full || "master_on" in keys)Feature.entries.toSet()
        else if(keys.any { key->key !in com.yagay.xhongguo.SettingsRegistry.allKeys &&
            !com.yagay.xhongguo.MineMenuPolicy.isDynamicKey(key) })Feature.entries.toSet()
        else Feature.entries.filterTo(linkedSetOf()) { it.affected(keys) }
    fun changed(before:Map<String,*>,after:Map<String,*>)=
        (before.keys+after.keys).filterTo(linkedSetOf()) { before[it]!=after[it] || before.containsKey(it)!=after.containsKey(it) }
    fun presentationModeChanged(keys:Set<String>)=keys.any {
        it in setOf("master_on","in_app_continuous_playback","in_app_mini_player","in_app_audio_bar","system_media_playback")
    }
    fun groups(keys:Set<String>):Set<Group> {
        if("master_on" in keys)return Group.entries.toSet()
        val result=linkedSetOf<Group>()
        for(k in keys)when {
            k in setOf("status_bar","top_zone","nav_bar_off")->result.add(Group.WINDOW)
            k=="notification_menu"->result.add(Group.NOTIFICATION)
            Feature.QUALITY.affected(k) || Feature.SWIPE.affected(k)->result.add(Group.QUALITY)
            k=="default_speed" || k=="default_speed_value"->result.add(Group.SPEED)
            Feature.PRESENTATION.affected(k)->result.add(Group.PRESENTATION)
            k in setOf("control_hide","player_bar","progress_off","pull_refresh","restore_controls_pause",
                "series_current_episode_label","disable_shopping_mall","hide_mine_shortcuts","hide_mine_drawer","hide_all_ads","ad_block") ||
                Feature.CONTROLS.affected(k) || Feature.MINE.affected(k) ||
                Feature.TIMELINE.affected(k) || Feature.AD.affected(k)->result.add(Group.CLEANUP)
            Feature.VIDEO_MENU.affected(k) || Feature.DANMAKU_MENU.affected(k)->Unit
            k.startsWith("audio_") || k.startsWith("ui_") || k.startsWith("download_limit_")->Unit
            else->result.add(Group.OTHER)
        }
        return if(Group.OTHER in result)Group.entries.toSet() else result
    }
}
