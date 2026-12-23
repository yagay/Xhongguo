package com.yagay.xhongguo

/** Shared settings metadata, dependency and search definitions. */
internal object SettingsCatalog {
    enum class Page(val title: String, val summary: String, val icon:String, val section:String) {
        HOME("X红果设置", "", "home", ""),
        BACKGROUND("后台与小窗", "系统媒体、持续播放、小窗设置", "layers", "播放体验"),
        AUDIO("音频中断与恢复", "其他应用音频、通话、音频焦点", "audio", "播放体验"),
        PLAYER("播放设置", "画质、倍速、音频、手势", "play", "播放体验"),
        DISPLAY("播放器显示", "进度条、播放信息、显示与亮度", "display", "界面与内容"),
        CONTROLS("播放器控件", "首页刷剧、全集播放、清屏预设", "panel-right", "界面与内容"),
        CONTENT("界面清理", "播放器、底部导航、我的页面、菜单", "grid", "界面与内容"),
        ADS("广告与内容过滤", "视频广告、推广组件、直播过滤", "scan", "界面与内容"),
        MODULE("其他设置", "红果设置、模块外观与入口", "tune", "模块管理"),
        ADVANCED("高级兼容设置", "旧版清理规则、历史功能", "status", "模块管理"),
        TOOLS("工具与诊断", "工具与诊断", "file", "模块管理"),
        GESTURES("手势操作", "双击、下拉刷新、顶部手势", "tune", "播放体验"),
        MENUS("播放器菜单", "长按菜单、弹幕点击菜单", "file", "界面与内容"),
        UNCLASSIFIED("未分类", "仅用于未注册配置的内部检查", "status", "")
    }

    // Root destinations follow the user's purpose; only large cleanup lists have child pages.
    val categories = listOf(Page.PLAYER,Page.BACKGROUND,Page.DISPLAY,Page.CONTENT,Page.ADS,Page.MODULE)
    val sections = categories.groupBy { it.section }.map { it.key to it.value }
    fun children(page:Page):List<Page> = when(page) {
        Page.CONTENT -> listOf(Page.CONTROLS,Page.MENUS)
        else -> emptyList()
    }
    fun parent(page:Page):Page = when(page) {
        Page.CONTROLS,Page.MENUS -> Page.CONTENT
        else -> Page.HOME
    }
    // Preserve old deep links and saved page names, not obsolete navigation rows.
    fun canonical(page:Page):Page = when(page) {
        Page.GESTURES,Page.AUDIO -> Page.PLAYER
        Page.ADVANCED -> Page.MODULE
        else -> page
    }
    val allPages=categories+categories.flatMap(::children)+Page.TOOLS
    fun contains(page:Page,member:Page)=member==page || member in children(page)

    val progressKeys=PlayerControlPolicy.Scope.entries.map { PlayerControlPolicy.Option(it,PlayerControlPolicy.Item.PROGRESS).key }.toSet()
    private val navigationKeys = PlayerControlPolicy.navigationKeys
    fun isNavigationKey(key:String)=key in navigationKeys

    fun page(key: String): Page = SurfaceAllowlist.region(key)?.let { region ->
        when(region) {
            SurfaceAllowlist.Region.VIDEO -> Page.MENUS
            SurfaceAllowlist.Region.BOTTOM,SurfaceAllowlist.Region.SHORTCUTS,SurfaceAllowlist.Region.DRAWER -> Page.CONTENT
            else -> Page.CONTROLS
        }
    } ?: if(key==OfficialSettingsCleanupPolicy.MASTER || OfficialSettingsCleanupPolicy.isDynamic(key))Page.CONTENT else if(HomeCategoryPolicy.isDynamic(key))Page.CONTROLS else if(VideoMenuPolicy.isDynamic(key))Page.MENUS else when (key) {
        PlayerControlPolicy.NAVIGATION_MASTER, "bottom_navigation_allowlist_mode", in navigationKeys -> Page.CONTENT
        SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR -> Page.CONTROLS
        SettingsKeys.LEGACY_HIDE_PROGRESS, in progressKeys -> Page.DISPLAY
        PlayerControlPolicy.MASTER, in PlayerControlPolicy.keys, "restore_controls_pause" -> Page.CONTROLS
        AdCleanupPolicy.MASTER, in AdCleanupPolicy.keys, in AdCleanupPolicy.minePromotionKeys -> Page.ADS
        VideoMenuPolicy.MASTER, VideoMenuPolicy.ALLOWLIST, in VideoMenuPolicy.keys, in DanmakuMenuPolicy.keys -> Page.MENUS
        in MineMenuPolicy.shortcuts, in MineMenuPolicy.drawer, "hide_mine_drawer" -> Page.CONTENT
        "master_on" -> Page.HOME
        "system_media_playback" -> Page.BACKGROUND
        "ui_theme", "ui_density", "ui_color", "ui_custom_rgb", "notification_menu", "video_longpress_settings",
        "auto_hide_unsupported", "show_unsupported", "show_experimental", in PanelPreferences.keys -> Page.MODULE
        SettingsKeys.BLOCK_HOST_HOTFIX -> Page.MODULE
        "official_playback_probe" -> Page.TOOLS
        "download_limit_unlimit", "download_limit_values", "download_limit_one_day_episode", "download_limit_one_day_series", "download_limit_total_series" -> Page.MODULE
        "in_app_continuous_playback", "in_app_mini_player", "in_app_audio_bar", "app_playback_mode", "mini_window_ratio", "mini_audio_bar_theme",
        "continuity_protect_unknown_pause", "continuity_protect_unknown_stop", "mini_fallback_bar" -> Page.BACKGROUND
        "audio_focus_pause", "audio_focus_auto_resume", "audio_focus_pause_duck",
        "audio_call_pause", "audio_call_auto_resume", "audio_external_pause",
        "audio_external_auto_resume", "audio_external_resume_delay_ms" -> Page.PLAYER
        SettingsKeys.MAX_QUALITY, SettingsKeys.DOWNLOAD_MAX_QUALITY, SettingsKeys.QUALITY_SMOOTH, SettingsKeys.QUALITY_BALANCED, "native_swipe_delayed_release", "default_speed", "default_speed_value", PlaybackSpeedPolicy.LOCK, PlaybackSpeedPolicy.EXPERIMENTAL -> Page.PLAYER
        SettingsKeys.DISABLE_DOUBLE_TAP, VideoGesturePolicy.REVEAL, VideoGesturePolicy.MENU, "top_zone", "pull_refresh",
        "double_tap_open_comment_portrait", "double_tap_open_comment_landscape", "landscape_reverse_rotation",
        in VideoFillPolicy.keys, in VideoGesturePolicy.keys -> Page.PLAYER
        "timeline_enabled", "timeline_home", "timeline_series", in TimelinePreferences.keys,
        "status_bar", SettingsKeys.HIDE_SYSTEM_NAVIGATION, "series_current_episode_label", "oled_protect" -> Page.DISPLAY
        "disable_shopping_mall", "hide_mine_shortcuts", "ad_block" -> Page.CONTENT
        "vip_unlock", "vip_icon" -> Page.MODULE
        else -> Page.UNCLASSIFIED
    }

    data class Definition(val key: String, val page: Page, val order: Int,
        val defaultEnabled: Boolean, val parentKeys: List<String>, val restartRequired: Boolean)

    private val defaultOn = setOf(SettingsKeys.DOWNLOAD_MAX_QUALITY,PlaybackSpeedPolicy.LOCK,VideoGesturePolicy.MENU,"video_longpress_settings", "disable_shopping_mall",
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
        val parents = if(key.startsWith(SurfaceAllowlist.PREFIX))SurfaceAllowlist.region(key)?.let { listOf(it.mode) }.orEmpty()
            else if(OfficialSettingsCleanupPolicy.isDynamic(key))listOf(OfficialSettingsCleanupPolicy.MASTER) else if(HomeCategoryPolicy.isDynamic(key))listOf(PlayerControlPolicy.MASTER) else if(VideoMenuPolicy.isDynamic(key))listOf(VideoMenuPolicy.MASTER) else when (key) {
            in PanelPreferences.keys -> listOf(PanelPreferences.ENTRY)
            "player_control_home_red_dot" -> emptyList()
            in navigationKeys -> listOf(PlayerControlPolicy.NAVIGATION_MASTER)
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
            "default_speed_value", PlaybackSpeedPolicy.LOCK, PlaybackSpeedPolicy.EXPERIMENTAL -> listOf("default_speed")
            "download_limit_values" -> listOf("download_limit_unlimit")
            else -> emptyList()
        }
        return Definition(key, page(key), rank(key), (key.startsWith(SurfaceAllowlist.PREFIX) && VideoMenuPolicy.isDynamic(SurfaceAllowlist.legacy(key)) || key in defaultOn || key in PanelPreferences.defaultOn || key in AdCleanupPolicy.defaults || key == "hide_mine_drawer" || key in MineMenuPolicy.legacyShortcuts || key in MineMenuPolicy.legacyDrawer), parents,
            (key in setOf(SettingsKeys.BLOCK_HOST_HOTFIX, "audio_external_pause", "download_limit_unlimit", "official_playback_probe", "hide_mine_shortcuts", "hide_mine_drawer") || MineMenuPolicy.parent(key) != null || key == AdCleanupPolicy.MASTER || key in AdCleanupPolicy.keys))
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
        VideoFillPolicy.PORTRAIT -> 14
        VideoFillPolicy.LANDSCAPE -> 15
        "default_speed" -> 20
        "default_speed_value" -> 21
        PlaybackSpeedPolicy.LOCK -> 22
        PlaybackSpeedPolicy.EXPERIMENTAL -> 23
        VideoGesturePolicy.PORTRAIT -> 30
        VideoGesturePolicy.LANDSCAPE -> 31
        SettingsKeys.DISABLE_DOUBLE_TAP -> 30
        VideoGesturePolicy.REVEAL, VideoGesturePolicy.MENU -> 31
        "pull_refresh" -> 40
        "top_zone" -> 41
        else -> 100
    }
}
