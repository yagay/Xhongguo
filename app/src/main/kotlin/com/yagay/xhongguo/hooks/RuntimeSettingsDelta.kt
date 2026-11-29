package com.yagay.xhongguo.hooks

/** Post-configuration reconciliation groups. Unknown keys request a full
 * reconciliation rather than silently missing a compatibility feature. */
internal object RuntimeSettingsDelta {
    enum class Group { CLEANUP, PRESENTATION, QUALITY, SPEED, WINDOW, NOTIFICATION, OTHER }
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
            k in setOf("max_quality","quality_smooth","quality_balanced","native_swipe_delayed_release")->result.add(Group.QUALITY)
            k=="default_speed" || k=="default_speed_value"->result.add(Group.SPEED)
            k.startsWith("in_app_") || k.startsWith("mini_") || k.startsWith("continuity_") ||
                k=="system_media_playback"->result.add(Group.PRESENTATION)
            k in setOf("control_hide","player_bar","progress_off","pull_refresh","restore_controls_pause",
                "series_current_episode_label","disable_shopping_mall","hide_mine_shortcuts","hide_mine_drawer","hide_all_ads","ad_block") ||
                k=="player_controls_custom" || k.startsWith("player_control_") || k.startsWith("mine_") ||
                k.startsWith("timeline_") || k.startsWith("ad_")->result.add(Group.CLEANUP)
            k=="hide_video_menu_items" || k.startsWith("video_menu_hide_") || k.startsWith("danmaku_click_menu_")->Unit
            k.startsWith("audio_") || k.startsWith("ui_") || k.startsWith("download_limit_")->Unit
            else->result.add(Group.OTHER)
        }
        return if(Group.OTHER in result)Group.entries.toSet() else result
    }
}
