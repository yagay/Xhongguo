package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.SettingsKeys
import com.yagay.xhongguo.SurfaceAllowlist

/** Post-configuration reconciliation groups. Unknown keys request a full
 * reconciliation rather than silently missing a compatibility feature. */
internal object RuntimeSettingsDelta {
    enum class Group { CLEANUP, PRESENTATION, QUALITY, SPEED, WINDOW, NOTIFICATION, OTHER }
    /** Configure subscriptions share this definition with reconciliation.
     * Keys remain persisted as before; no backup or preference migration. */
    enum class Feature(val patterns:List<String>,val group:Group?=null) {
        CONTROLS(listOf("player_controls_custom","player_control_*","page_navigation_custom","bottom_navigation_allowlist_mode"),Group.CLEANUP),
        DANMAKU_MENU(listOf("danmaku_click_menu_*")),
        VIDEO_MENU(listOf("hide_video_menu_items","video_menu_hide_*",com.yagay.xhongguo.VideoMenuPolicy.DYNAMIC_PREFIX+"*",com.yagay.xhongguo.VideoMenuPolicy.ALLOWLIST,com.yagay.xhongguo.VideoGesturePolicy.MENU)),
        PRESENTATION(listOf("in_app_*","mini_*","continuity_*","system_media_playback"),Group.PRESENTATION),
        TIMELINE(listOf("timeline_*","player_controls_custom","player_control_*",SettingsKeys.LEGACY_HIDE_PROGRESS,"restore_controls_pause"),Group.CLEANUP),
        EPISODE_LABEL(listOf("series_current_episode_label"),Group.CLEANUP),
        AUDIO(listOf("audio_*","system_media_playback")),
        AD(listOf("hide_all_ads","ad_*"),Group.CLEANUP),
        MINE(listOf("mine_*","hide_mine_shortcuts","hide_mine_drawer","hide_all_ads","ad_*"),Group.CLEANUP),
        QUALITY(listOf(SettingsKeys.MAX_QUALITY,"quality_*"),Group.QUALITY),
        SWIPE(listOf("native_swipe_delayed_release"),Group.QUALITY);
        fun affected(key:String):Boolean {
            val surface=SurfaceAllowlist.region(key)
            if(surface!=null)return this==when(surface) {
                SurfaceAllowlist.Region.VIDEO -> VIDEO_MENU
                SurfaceAllowlist.Region.SHORTCUTS,SurfaceAllowlist.Region.DRAWER -> MINE
                else -> CONTROLS
            }
            return patterns.any { pattern->if(pattern.endsWith("*"))key.startsWith(pattern.dropLast(1)) else key==pattern }
        }
        fun affected(keys:Set<String>)=keys.any { affected(it) }
    }
    private fun subscribers(key:String)=Feature.entries.filter { it.affected(key) }
    private val directGroups=mapOf(
        "status_bar" to Group.WINDOW,"top_zone" to Group.WINDOW,SettingsKeys.HIDE_SYSTEM_NAVIGATION to Group.WINDOW,
        "notification_menu" to Group.NOTIFICATION,"default_speed" to Group.SPEED,"default_speed_value" to Group.SPEED,com.yagay.xhongguo.PlaybackSpeedPolicy.LOCK to Group.SPEED,com.yagay.xhongguo.PlaybackSpeedPolicy.EXPERIMENTAL to Group.SPEED,
        SettingsKeys.LEGACY_CLEAR_SCREEN to Group.CLEANUP,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR to Group.CLEANUP,"pull_refresh" to Group.CLEANUP,
        "disable_shopping_mall" to Group.CLEANUP)
    private val groupOrder=listOf(Group.QUALITY,Group.PRESENTATION,Group.CLEANUP)
    private fun group(key:String):Group? {
        directGroups[key]?.let { return it }
        val matched=subscribers(key)
        groupOrder.firstOrNull { g->matched.any { it.group==g } }?.let { return it }
        if(matched.any { it==Feature.VIDEO_MENU || it==Feature.DANMAKU_MENU } ||
            key.startsWith("audio_") || key.startsWith("ui_") || key.startsWith("download_limit_") || key==SettingsKeys.DOWNLOAD_MAX_QUALITY)return null
        return Group.OTHER
    }
    fun configure(keys:Set<String>,full:Boolean):Set<Feature> =
        if(full || "master_on" in keys)Feature.entries.toSet()
        else if(keys.any { key->com.yagay.xhongguo.SettingsRegistry.typeOf(key,allowDynamic=true)==null })Feature.entries.toSet()
        else keys.flatMap(::subscribers).toSet().let { matched->Feature.entries.filterTo(linkedSetOf()) { it in matched } }
    fun changed(before:Map<String,*>,after:Map<String,*>)=
        (before.keys+after.keys).filterTo(linkedSetOf()) { before[it]!=after[it] || before.containsKey(it)!=after.containsKey(it) }
    fun presentationModeChanged(keys:Set<String>)=keys.any {
        it in setOf("master_on","in_app_continuous_playback","in_app_mini_player","in_app_audio_bar","system_media_playback")
    }
    fun groups(keys:Set<String>):Set<Group> {
        if("master_on" in keys)return Group.entries.toSet()
        val result=linkedSetOf<Group>()
        for(k in keys)group(k)?.let(result::add)
        return if(Group.OTHER in result)Group.entries.toSet() else result
    }
}
