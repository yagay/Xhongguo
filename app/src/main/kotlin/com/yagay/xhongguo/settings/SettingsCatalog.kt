package com.yagay.xhongguo

/** Shared settings metadata, dependency and search definitions. */
internal object SettingsCatalog {
    enum class Page(val title: String, val summary: String, val icon:String, val section:String) {
        HOME("X红果设置", "", "home", ""),
        BACKGROUND("持续播放与小窗", "后台播放、视频小窗、迷你播放条、系统媒体", "layers", "播放体验"),
        AUDIO("音频管理", "其他应用音频、通话、音频焦点", "audio", "播放体验"),
        PLAYER("播放设置", "画质、倍速、滑动性能", "play", "播放体验"),
        DISPLAY("播放器显示", "进度条时间、当前集数、沉浸显示", "display", "界面与内容"),
        CONTROLS("播放器控件", "首页刷剧、全集播放、清屏预设", "panel-right", "界面与内容"),
        CONTENT("页面精简", "底部导航、商城、我的页面", "grid", "界面与内容"),
        ADS("广告与推广", "视频广告、直播、推广组件", "scan", "界面与内容"),
        MODULE("模块外观与入口", "主题、颜色、密度、快捷入口", "tune", "模块管理"),
        ADVANCED("高级设置", "实验功能、兼容策略、下载配置", "status", "模块管理"),
        TOOLS("工具与诊断", "工具与诊断", "file", "模块管理"),
        GESTURES("手势操作", "双击、下拉刷新、顶部手势", "tune", "播放体验"),
        MENUS("播放器菜单", "长按菜单、弹幕点击菜单", "grid", "界面与内容")
    }

    val categories = listOf(Page.PLAYER,Page.BACKGROUND,Page.AUDIO,Page.GESTURES,
        Page.DISPLAY,Page.CONTROLS,Page.MENUS,Page.CONTENT,Page.ADS,Page.MODULE,Page.ADVANCED,Page.TOOLS)
    val sections = categories.groupBy { it.section }.map { it.key to it.value }

    private val navigationKeys = PlayerControlPolicy.options.filter { it.item.group=="底部导航" }.map { it.key }.toSet()
    fun isNavigationKey(key:String)=key in navigationKeys

    fun page(key: String): Page = when (key) {
        in navigationKeys -> Page.CONTENT
        SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, SettingsKeys.LEGACY_HIDE_PROGRESS -> Page.ADVANCED
        PlayerControlPolicy.MASTER, in PlayerControlPolicy.keys, "restore_controls_pause" -> Page.CONTROLS
        AdCleanupPolicy.MASTER, in AdCleanupPolicy.keys, in AdCleanupPolicy.minePromotionKeys -> Page.ADS
        VideoMenuPolicy.MASTER, in VideoMenuPolicy.keys, in DanmakuMenuPolicy.keys -> Page.MENUS
        in MineMenuPolicy.shortcuts, in MineMenuPolicy.drawer, "hide_mine_drawer" -> Page.CONTENT
        "master_on" -> Page.HOME
        "system_media_playback" -> Page.BACKGROUND
        "ui_theme", "ui_density", "ui_color", "ui_custom_rgb", "notification_menu", "video_longpress_settings",
        "auto_hide_unsupported", "show_unsupported", "show_experimental" -> Page.MODULE
        "oled_protect", "official_playback_probe", "download_limit_unlimit", "download_limit_values", "download_limit_one_day_episode", "download_limit_one_day_series", "download_limit_total_series" -> Page.ADVANCED
        "in_app_continuous_playback", "in_app_mini_player", "in_app_audio_bar", "app_playback_mode", "mini_window_ratio", "mini_audio_bar_theme",
        "continuity_protect_unknown_pause", "continuity_protect_unknown_stop", "mini_fallback_bar" -> Page.BACKGROUND
        "audio_focus_pause", "audio_focus_auto_resume", "audio_focus_pause_duck",
        "audio_call_pause", "audio_call_auto_resume", "audio_external_pause",
        "audio_external_auto_resume", "audio_external_resume_delay_ms" -> Page.AUDIO
        SettingsKeys.MAX_QUALITY, SettingsKeys.QUALITY_SMOOTH, SettingsKeys.QUALITY_BALANCED, "native_swipe_delayed_release", "default_speed", "default_speed_value" -> Page.PLAYER
        SettingsKeys.DISABLE_DOUBLE_TAP, "pull_refresh", "top_zone" -> Page.GESTURES
        "timeline_enabled", "timeline_home", "timeline_series", in TimelinePreferences.keys,
        "status_bar", SettingsKeys.HIDE_SYSTEM_NAVIGATION, "series_current_episode_label" -> Page.DISPLAY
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
        SettingsKeys.MAX_QUALITY -> 10
        SettingsKeys.QUALITY_SMOOTH -> 11
        SettingsKeys.QUALITY_BALANCED -> 12
        "native_swipe_delayed_release" -> 13
        "default_speed" -> 20
        "default_speed_value" -> 21
        SettingsKeys.DISABLE_DOUBLE_TAP -> 30
        "pull_refresh" -> 40
        "top_zone" -> 41
        else -> 100
    }
}
