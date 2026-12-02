package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*

/** Presentation roles are not preference types or runtime capabilities. */
internal object SettingsRowPolicy {
    enum class Role { MASTER, SWITCH, CLEANUP, VALUE, COMPLEX }
    private val detailed=setOf("system_media_playback","app_playback_mode","continuity_protect_unknown_pause",
        "continuity_protect_unknown_stop","native_swipe_delayed_release","oled_protect","vip_unlock",
        "official_playback_probe",SettingsConsolidation.MALL,SettingsKeys.LEGACY_HIDE_PROGRESS,
        SettingsKeys.LEGACY_CLEAR_SCREEN,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR)
    fun role(item:SettingsSchema.Item,items:List<SettingsSchema.Item>):Role=when {
        item.key=="master_on" || item.key in setOf(PlayerControlPolicy.MASTER,AdCleanupPolicy.MASTER) ||
            SettingsGroups.isGroupMaster(item,items) -> Role.MASTER
        item.key in detailed || item.key in FeatureAvailabilityPolicy.experimental -> Role.COMPLEX
        item.kind!=SettingsSchema.Kind.SWITCH -> Role.VALUE
        SettingsGroups.compact(item) -> Role.CLEANUP
        else -> Role.SWITCH
    }
    fun showSummary(role:Role)=role==Role.MASTER || role==Role.COMPLEX
    fun showSummary(role:Role,item:SettingsSchema.Item)=showSummary(role) || SettingsFeaturePolicy.needsSummary(item.key) || item.kind==SettingsSchema.Kind.ACTION_VISIBILITY
    fun showInfo(role:Role)=role==Role.COMPLEX
    fun hideWhenParentOff(item:SettingsSchema.Item)=item.key.startsWith("audio_") && item.parents.isNotEmpty() ||
        item.key in setOf("timeline_home","timeline_series")
}
