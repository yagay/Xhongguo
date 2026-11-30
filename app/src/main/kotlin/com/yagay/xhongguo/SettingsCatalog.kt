package com.yagay.xhongguo

/** Shared settings metadata, dependency and search definitions. */
internal object SettingsCatalog {
    enum class Page(val title: String, val summary: String) {
        HOME("Xhongguo 设置", ""),
        BACKGROUND("后台与小窗", "应用内持续播放、小窗"),
        AUDIO("音频中断与恢复", "其他应用音频、通话、音频焦点"),
        PLAYER("播放器与手势", "画质、倍速、双击与刷新手势"),
        DISPLAY("界面精简", "状态栏、系统导航栏、播放器界面"),
        CONTROLS("播放器控件清理", "首页刷剧、全集播放、独立控件开关"),
        CONTENT("内容管理", "商城、我的页面、播放器菜单"),
        ADS("广告清理", "广告总开关、视频广告、推广卡片与挂件"),
        MODULE("模块设置", "主题、密度、入口"),
        ADVANCED("高级功能", "实验功能与诊断"),
        TOOLS("工具与诊断", "通知快捷菜单、下载限制、日志")
    }

    val categories = listOf(Page.BACKGROUND, Page.AUDIO, Page.PLAYER,
        Page.DISPLAY, Page.CONTROLS, Page.CONTENT, Page.ADS, Page.MODULE, Page.ADVANCED, Page.TOOLS)

    fun page(key: String): Page = when (key) {
        PlayerControlPolicy.MASTER, in PlayerControlPolicy.keys, "control_hide", "player_bar", "progress_off", "restore_controls_pause" -> Page.CONTROLS
        AdCleanupPolicy.MASTER, in AdCleanupPolicy.keys, in AdCleanupPolicy.minePromotionKeys -> Page.ADS
        VideoMenuPolicy.MASTER, in VideoMenuPolicy.keys, in DanmakuMenuPolicy.keys -> Page.CONTENT
        in MineMenuPolicy.shortcuts, in MineMenuPolicy.drawer, "hide_mine_drawer" -> Page.CONTENT
        "master_on" -> Page.HOME
        "system_media_playback" -> Page.BACKGROUND
        "ui_theme", "ui_density", "ui_color", "ui_custom_rgb", "notification_menu", "video_longpress_settings",
        "auto_hide_unsupported", "show_unsupported", "show_experimental" -> Page.MODULE
        "oled_protect", "official_playback_probe" -> Page.ADVANCED
        "in_app_continuous_playback", "in_app_mini_player", "in_app_audio_bar", "app_playback_mode", "mini_window_ratio", "mini_audio_bar_theme",
        "continuity_protect_unknown_pause", "continuity_protect_unknown_stop", "mini_fallback_bar" -> Page.BACKGROUND
        "audio_focus_pause", "audio_focus_auto_resume", "audio_focus_pause_duck",
        "audio_call_pause", "audio_call_auto_resume", "audio_external_pause",
        "audio_external_auto_resume", "audio_external_resume_delay_ms" -> Page.AUDIO
        "max_quality", "quality_smooth", "quality_balanced", "native_swipe_delayed_release", "default_speed", "default_speed_value", "double_tap_comment",
        "pull_refresh", "top_zone", "timeline_enabled", "timeline_home", "timeline_series",
        in TimelinePreferences.keys -> Page.PLAYER
        "status_bar", "nav_bar_off", "series_current_episode_label" -> Page.DISPLAY
        "disable_shopping_mall", "hide_mine_shortcuts", "ad_block",
        "vip_unlock", "vip_icon" -> Page.CONTENT
        else -> Page.TOOLS
    }

    data class Definition(val key: String, val page: Page, val order: Int,
        val defaultEnabled: Boolean, val parentKeys: List<String>, val restartRequired: Boolean)

    private val defaultOn = setOf("video_longpress_settings", "disable_shopping_mall",
        "hide_mine_shortcuts", "hide_all_ads", "audio_focus_pause", "audio_call_pause",
        "audio_call_auto_resume", "audio_external_pause", "audio_external_auto_resume", "show_unsupported", "show_experimental", "timeline_enabled", "timeline_home", "timeline_series", "continuity_protect_unknown_pause", "mini_fallback_bar")
    private var definitions=mutableMapOf<String,Definition>()
    private var knownDrawer:Map<String,String>?=null
    private var knownShortcuts:Map<String,String>?=null
    @Synchronized fun definition(key:String):Definition {
        val drawer=MineMenuPolicy.drawer
        val shortcuts=MineMenuPolicy.shortcuts
        if(knownDrawer!==drawer || knownShortcuts!==shortcuts) {
            definitions.clear();knownDrawer=drawer;knownShortcuts=shortcuts
        }
        definitions[key]?.let { return it }
        val result=buildDefinition(key)
        if(definitions.size<1024)definitions[key]=result
        return result
    }
    private fun buildDefinition(key: String): Definition {
        val parents = when (key) {
            in PlayerControlPolicy.keys -> listOf(PlayerControlPolicy.MASTER)
            in AdCleanupPolicy.keys, in AdCleanupPolicy.minePromotionKeys -> listOf(AdCleanupPolicy.MASTER)
            in VideoMenuPolicy.keys -> listOf(VideoMenuPolicy.MASTER)
            in MineMenuPolicy.shortcuts -> listOf("hide_mine_shortcuts")
            in MineMenuPolicy.drawer -> listOf("hide_mine_drawer")
            "audio_external_auto_resume" -> listOf("audio_external_pause")
            "audio_external_resume_delay_ms" -> listOf("audio_external_pause", "audio_external_auto_resume")
            "audio_focus_auto_resume", "audio_focus_pause_duck" -> listOf("audio_focus_pause")
            "audio_call_auto_resume" -> listOf("audio_call_pause")
            "mini_window_ratio", "mini_fallback_bar" -> listOf("in_app_mini_player")
            "timeline_home", "timeline_series", in TimelinePreferences.keys -> listOf("timeline_enabled")
            "default_speed_value" -> listOf("default_speed")
            "download_limit_values" -> listOf("download_limit_unlimit")
            else -> emptyList()
        }
        return Definition(key, page(key), rank(key), (key in defaultOn || key in AdCleanupPolicy.keys || key == "hide_mine_drawer" || key in MineMenuPolicy.legacyShortcuts || key in MineMenuPolicy.legacyDrawer), parents,
            (key in setOf("audio_external_pause", "download_limit_unlimit", "official_playback_probe", "hide_mine_shortcuts", "hide_mine_drawer") || MineMenuPolicy.parent(key) != null || key == AdCleanupPolicy.MASTER || key in AdCleanupPolicy.keys))
    }

    fun otherMode(key: String): String? = when (key) {
        "in_app_continuous_playback" -> "in_app_mini_player"
        "in_app_mini_player" -> "in_app_continuous_playback"
        else -> null
    }

    // Consistent grouping order even when a host does not expose every item.
    fun rank(key: String): Int = when (key) {
        "audio_external_pause" -> 10
        "audio_external_auto_resume" -> 11
        "audio_external_resume_delay_ms" -> 12
        "audio_focus_pause" -> 20
        "audio_focus_auto_resume" -> 21
        "audio_focus_pause_duck" -> 22
        "audio_call_pause" -> 30
        "audio_call_auto_resume" -> 31
        "in_app_continuous_playback" -> 10
        "continuity_protect_unknown_pause" -> 11
        "continuity_protect_unknown_stop" -> 12
        "in_app_mini_player" -> 20
        "mini_window_ratio" -> 21
        "mini_audio_bar_theme" -> 22
        "max_quality" -> 10
        "quality_smooth" -> 11
        "quality_balanced" -> 12
        "native_swipe_delayed_release" -> 13
        "default_speed" -> 20
        "default_speed_value" -> 21
        "double_tap_comment" -> 30
        "pull_refresh" -> 40
        "top_zone" -> 41
        else -> 100
    }
}
