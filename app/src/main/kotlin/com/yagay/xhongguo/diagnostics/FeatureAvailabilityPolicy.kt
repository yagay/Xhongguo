package com.yagay.xhongguo

/** Pure policy: absence of an observation never means unsupported. */
internal object FeatureAvailabilityPolicy {
    enum class State(val title: String) {
        READY("已注册 · 效果待验证"), VERIFIED("已观察生效"), TRIGGERED("已触发 · 等待效果证据"), MATCHED("已匹配 · 等待注册"), MISSING("等待匹配 · 目标缺失"), ERROR("执行异常"), PARTIAL("部分支持 / 条件适用"),
        UNSUPPORTED("不支持"), UNKNOWN("尚未检测"), LOCAL("模块自身功能")
    }
    data class Evidence(val state: State, val reason: String)
    val local = setOf("master_on", "ui_theme", "ui_density", "ui_color", "ui_custom_rgb",
        "auto_hide_unsupported", "show_unsupported", "show_experimental", "vip_icon", PlayerControlPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER) + PanelPreferences.keys
    val retired = SettingsConsolidation.retired
    val experimental = setOf("oled_protect", "in_app_mini_player", "continuity_protect_unknown_stop","system_media_playback","app_playback_mode")
    val dependencies = mapOf("default_speed_value" to "default_speed",PlaybackSpeedPolicy.LOCK to "default_speed",PlaybackSpeedPolicy.EXPERIMENTAL to "default_speed",
        "continuity_protect_unknown_pause" to "app_playback_mode",
        "continuity_protect_unknown_stop" to "app_playback_mode",
        "mini_fallback_bar" to "app_playback_mode",
        "audio_external_auto_resume" to "audio_external_pause",
        "audio_external_resume_delay_ms" to "audio_external_pause",
        "audio_call_auto_resume" to "audio_call_pause",
        "audio_focus_auto_resume" to "audio_focus_pause",
        "audio_focus_pause_duck" to "audio_focus_pause",
        "download_limit_values" to "download_limit_unlimit") +
        (TimelinePreferences.keys+setOf("timeline_home","timeline_series")).associateWith { "timeline_enabled" } +
        MineMenuPolicy.shortcuts.keys.associateWith { "hide_mine_shortcuts" } +
        MineMenuPolicy.drawer.keys.associateWith { "hide_mine_drawer" }
    // Legacy preferences remain readable for backups but cannot hide any function.
    @Suppress("UNUSED_PARAMETER")
    fun visible(state: State, autoHide: Boolean, showUnsupported: Boolean): Boolean = true
    fun aggregate(values: List<Evidence>): Evidence {
        if (values.isEmpty()) return Evidence(State.UNKNOWN, "未安装或未检测目标客户端")
        if (values.size == 1) return values.single()
        if (values.all { it.state == State.UNSUPPORTED })
            return Evidence(State.UNSUPPORTED, values.map { it.reason }.distinct().joinToString("；"))
        if (values.all { it.state == values.first().state }) return Evidence(values.first().state, values.map { it.reason }.distinct().joinToString("；"))
        if (values.any { it.state in setOf(State.PARTIAL, State.READY, State.VERIFIED, State.TRIGGERED, State.MATCHED, State.MISSING, State.ERROR) } ||
            values.any { it.state == State.UNSUPPORTED })
            return Evidence(State.PARTIAL, "各客户端支持情况不同或仍需验证")
        return Evidence(State.UNKNOWN, "等待目标进程报告")
    }
    fun inherited(value:Evidence):Evidence = if(value.state==State.VERIFIED) Evidence(State.PARTIAL,"上级功能有执行证据；此项仍需独立验证") else value
    fun key(key: String): String = if(key==VideoGesturePolicy.REVEAL)SettingsKeys.DISABLE_DOUBLE_TAP else AdCleanupPolicy.parent(key) ?: MineMenuPolicy.parent(key) ?: dependencies[key] ?: key
}
