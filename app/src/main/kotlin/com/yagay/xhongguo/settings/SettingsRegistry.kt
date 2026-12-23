package com.yagay.xhongguo

/** Canonical persisted key/type/range registry. UI-only composite entries are
 * intentionally separate, and existing stored keys remain compatible. */
internal object SettingsRegistry {
    private val baseBooleans = setOf(
        SettingsKeys.BLOCK_HOST_HOTFIX,
        "master_on", "status_bar", SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, "ad_block",
        "pull_refresh", "top_zone", SettingsKeys.HIDE_SYSTEM_NAVIGATION, SettingsKeys.LEGACY_HIDE_PROGRESS,
        "restore_controls_pause", "vip_unlock", "vip_icon", SettingsKeys.MAX_QUALITY,
        "default_speed", PlaybackSpeedPolicy.LOCK, PlaybackSpeedPolicy.EXPERIMENTAL, SettingsKeys.DISABLE_DOUBLE_TAP, VideoGesturePolicy.REVEAL, VideoGesturePolicy.MENU, "oled_protect", SettingsKeys.QUALITY_SMOOTH, SettingsKeys.QUALITY_BALANCED, "native_swipe_delayed_release",
        "notification_menu", SettingsKeys.DOWNLOAD_MAX_QUALITY, "download_limit_unlimit", "video_longpress_settings",
        "double_tap_open_comment_portrait", "double_tap_open_comment_landscape", "landscape_reverse_rotation",
        "disable_shopping_mall", "in_app_mini_player", "system_media_playback",
        "in_app_continuous_playback", "in_app_audio_bar", "continuity_protect_unknown_pause", "continuity_protect_unknown_stop", "mini_fallback_bar", "audio_focus_pause", "audio_call_pause", "audio_focus_auto_resume", "audio_call_auto_resume", "audio_focus_pause_duck", "audio_external_pause", "audio_external_auto_resume",
        VideoMenuPolicy.ALLOWLIST, "bottom_navigation_allowlist_mode", "hide_mine_shortcuts", "hide_mine_drawer", "hide_all_ads", "official_playback_probe",
        "mine_hide_benefits", "mine_hide_orders", "mine_hide_messages", "mine_hide_games", "mine_hide_following", "mine_hide_creator", "mine_hide_wallet", "mine_hide_membership", "mine_hide_game_center",
        "auto_hide_unsupported", "show_unsupported", "show_experimental",
        "timeline_enabled", "timeline_home", "timeline_series", "series_current_episode_label"
    )

    const val EXTERNAL_RESUME_DELAY="audio_external_resume_delay_ms"
    val resumeDelays=listOf(1000,2000,3000,5000,10000)
    val speedOptions=PlaybackSpeedPolicy.presets
    val downloadKeys=listOf("download_limit_one_day_episode","download_limit_one_day_series","download_limit_total_series")
    data class IntSpec(val values:IntRange,val default:Int)
    private val integers=linkedMapOf(
        EXTERNAL_RESUME_DELAY to IntSpec(1000..10000,1000),
        "ui_theme" to IntSpec(0..3,0),
        "ui_density" to IntSpec(0..1,0),
        "ui_color" to IntSpec(0..7,2),
        "ui_custom_rgb" to IntSpec(0..0xFFFFFF,0x287C68),
        "mini_window_ratio" to IntSpec(0..2,0),
        VideoGesturePolicy.PORTRAIT to IntSpec(0..4,0),
        VideoGesturePolicy.LANDSCAPE to IntSpec(0..4,0),
        VideoFillPolicy.PORTRAIT to IntSpec(0..2,0),
        VideoFillPolicy.LANDSCAPE to IntSpec(0..2,0),
        "mini_audio_bar_theme" to IntSpec(0..2,0),
        PanelPreferences.MODE to IntSpec(0..2,0),
        PanelPreferences.HEIGHT to IntSpec(30..100,90),
        PanelPreferences.DIM to IntSpec(0..80,40),
        PanelPreferences.DENSITY to IntSpec(0..2,0)
    )+downloadKeys.associateWith { IntSpec(1..999_999_999,99999) }+
        TimelinePreferences.specs.associate { it.key to IntSpec(it.values,it.default) }
    val intKeys:Set<String> = integers.keys
    val floatKeys:Set<String> = setOf("default_speed_value")
    fun validInt(key:String,value:Int)=value in (integers[key]?.values ?: (1..999_999_999))
    fun defaultInt(key:String):Int=integers[key]?.default ?: 0
    fun normalizeInt(key:String,value:Int):Int=integers[key]?.values?.let { value.coerceIn(it.first,it.last) } ?: value
    fun defaultFloat(key:String):Float=if(key in floatKeys)1f else 0f
    fun validSpeed(value:Float,strict:Boolean=true)=value.isFinite() && (!strict || PlaybackSpeedPolicy.valid(value))
    private val fixedBooleans=baseBooleans+PanelPreferences.booleans+VideoMenuPolicy.keys+VideoMenuPolicy.MASTER+
        DanmakuMenuPolicy.keys+AdCleanupPolicy.keys+PlayerControlPolicy.keys+PlayerControlPolicy.MASTER+PlayerControlPolicy.NAVIGATION_MASTER+OfficialSettingsCleanupPolicy.MASTER
    private data class Keys(val drawer:Map<String,String>,val shortcuts:Map<String,String>,val home:Map<String,String>,val official:Map<String,String>,val video:Map<String,String>,val booleans:Set<String>,val all:Set<String>)
    @Volatile private var snapshot:Keys?=null
    @Synchronized private fun keys():Keys {
        val drawer=MineMenuPolicy.drawer
        val shortcuts=MineMenuPolicy.shortcuts
        val home=HomeCategoryPolicy.discovered
        val official=OfficialSettingsCleanupPolicy.discovered
        val video=VideoMenuPolicy.discovered
        snapshot?.takeIf { it.drawer===drawer && it.shortcuts===shortcuts && it.home===home && it.official===official && it.video===video }?.let { return it }
        val base=fixedBooleans+drawer.keys+shortcuts.keys+home.keys+official.keys+video.keys
        val booleans=base+SurfaceAllowlist.modes+SurfaceAllowlist.choices(base)
        return Keys(drawer,shortcuts,home,official,video,booleans,booleans+intKeys+floatKeys).also { snapshot=it }
    }
    val booleanKeys:Set<String> get()=keys().booleans
    val allKeys:Set<String> get()=keys().all
    fun defaultBoolean(key:String)=SettingsCatalog.definition(key).defaultEnabled
    enum class ValueType { BOOLEAN, INTEGER, FLOAT }
    fun typeOf(key:String,allowDynamic:Boolean=false):ValueType?=when {
        key in booleanKeys || (allowDynamic && (key.startsWith(SurfaceAllowlist.PREFIX) && SurfaceAllowlist.region(key)!=null || AdCleanupPolicy.isRule(key) || MineMenuPolicy.isDynamicKey(key) || MineMenuPolicy.isShortcutKey(key) || HomeCategoryPolicy.isDynamic(key) || HomeCategoryPolicy.legacyCanonical(key)!=null || OfficialSettingsCleanupPolicy.isDynamic(key) || VideoMenuPolicy.isDynamic(key)))->ValueType.BOOLEAN
        key in intKeys->ValueType.INTEGER
        key in floatKeys->ValueType.FLOAT
        else->null
    }
    fun validValue(key:String,value:Any?,strictSpeed:Boolean=true,allowDynamic:Boolean=false):Boolean=when(typeOf(key,allowDynamic)) {
        ValueType.BOOLEAN->value is Boolean
        ValueType.INTEGER->value is Int && validInt(key,value)
        ValueType.FLOAT->value is Float && validSpeed(value,strictSpeed)
        null->false
    }
    data class Descriptor(val key:String,val type:ValueType,val defaultValue:Any?,
        val range:IntRange?,val catalog:SettingsCatalog.Definition)
    fun descriptor(key:String,allowDynamic:Boolean=false):Descriptor? {
        val type=typeOf(key,allowDynamic) ?: return null
        val value=when(type) {
            ValueType.BOOLEAN->defaultBoolean(key)
            ValueType.INTEGER->defaultInt(key)
            ValueType.FLOAT->defaultFloat(key)
        }
        return Descriptor(key,type,value,integers[key]?.values,SettingsCatalog.definition(key))
    }
    fun defaultValue(key:String):Any?=descriptor(key)?.defaultValue
}
/** One codec for the existing three display preference keys. */
internal object AppPlaybackModePolicy {
    val labels=listOf("关闭","纯音频持续播放","迷你播放条","视频小窗")
    fun read(continuous:Boolean,audioBar:Boolean,mini:Boolean):Int=
        if(continuous) { if(audioBar)2 else 1 } else if(mini)3 else 0
    fun values(mode:Int):Map<String,Boolean> = mapOf(
        "in_app_continuous_playback" to (mode==1 || mode==2),
        "in_app_audio_bar" to (mode==2),
        "in_app_mini_player" to (mode==3))
}
