package com.yagay.xhongguo

/** Semantics of stored configuration; never infer successful native execution from registration. */
internal object SettingsFeaturePolicy {
    enum class State { OFF, LOCAL, MASTER_OFF, PARENT_OFF, CONFLICT, RESTART_REQUIRED, CONDITIONAL, REGISTERED, VERIFIED, TRIGGERED, MATCHED, MISSING, ERROR, UNKNOWN, UNSUPPORTED }
    data class Status(val state:State,val message:String)
    private val previous=mapOf(
        "continuity_protect_unknown_pause" to "防止自动暂停",
        "continuity_protect_unknown_stop" to "防止自动停止",
        "native_swipe_delayed_release" to "滑动切集优化",
        SettingsKeys.MAX_QUALITY to "默认画质",
        "oled_protect" to "OLED 亮度保护",
        "top_zone" to "禁用顶部下滑手势",
        SettingsKeys.HIDE_SYSTEM_NAVIGATION to "隐藏系统导航条",
        "timeline_enabled" to "进度条时间显示",
        "audio_external_auto_resume" to "停止后自动恢复",
        "audio_external_resume_delay_ms" to "恢复延迟",
        "audio_focus_pause_duck" to "降低音量请求时暂停",
        "notification_menu" to "通知栏快捷入口",
        "hide_mine_shortcuts" to "快捷入口管理",
        "hide_mine_drawer" to "侧边菜单管理",
        PlayerControlPolicy.MASTER to "自定义控件隐藏",
        AdCleanupPolicy.MASTER to "广告与推广总开关")
    fun previousTitle(key:String)=previous[key].orEmpty()
    private val explanations=setOf(SettingsKeys.BLOCK_HOST_HOTFIX,"series_current_episode_label","restore_controls_pause","audio_external_auto_resume",
        "audio_external_resume_delay_ms","audio_focus_pause_duck","top_zone","notification_menu","mini_window_ratio",
        "mini_audio_bar_theme",SettingsKeys.DOWNLOAD_MAX_QUALITY,"download_limit_unlimit","video_longpress_settings",SettingsKeys.HIDE_SYSTEM_NAVIGATION,
        "mine_hide_gold",AdCleanupPolicy.Category.FEED.key,AdCleanupPolicy.Category.LIVE.key,DanmakuMenuPolicy.DISABLE)
    private val controlExplanations=setOf(PlayerControlPolicy.Item.DANMAKU,PlayerControlPolicy.Item.SERIES_EPISODE,
        PlayerControlPolicy.Item.EPISODE,PlayerControlPolicy.Item.SHARE,PlayerControlPolicy.Item.SERIES_BACK,
        PlayerControlPolicy.Item.WATCH_FULLSCREEN,PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS,PlayerControlPolicy.Item.GUIDE_BUBBLES,
        PlayerControlPolicy.Item.HOT_COMMENT,PlayerControlPolicy.Item.ALBUM_ARROW,PlayerControlPolicy.Item.SERIES_SELECTOR_ARROW,
        PlayerControlPolicy.Item.CLEAR_SCREEN_ENTRY)
    private val controls=PlayerControlPolicy.options.associateBy { it.key }
    fun needsSummary(key:String)=key in explanations || controls[key]?.item in controlExplanations
    fun masterIndependent(key:String)=key=="master_on" || key.startsWith("ui_") ||
        key in setOf("official_playback_probe","notification_menu","video_longpress_settings")
    fun progressHidden(scope:PlayerControlPolicy.Scope,read:(String)->Boolean)=
        read(SettingsKeys.LEGACY_HIDE_PROGRESS) || read(PlayerControlPolicy.MASTER) && read(SettingsConsolidation.progressKey(scope))
    fun conflict(key:String,read:(String)->Boolean):String? {
        fun hidden(scope:PlayerControlPolicy.Scope,item:PlayerControlPolicy.Item)=read(PlayerControlPolicy.MASTER) &&
            read(PlayerControlPolicy.Option(scope,item).key)
        val home=progressHidden(PlayerControlPolicy.Scope.HOME,read)
        val series=progressHidden(PlayerControlPolicy.Scope.SERIES,read)
        val restore=read("restore_controls_pause")
        if(key=="timeline_home" && home || key=="timeline_series" && series ||
            (key=="timeline_enabled" || key in TimelinePreferences.keys) && home && series)
            return if(restore)"进度条隐藏；仅暂停恢复时可能显示" else "进度条已隐藏，时间暂不显示"
        if(key=="series_current_episode_label" && hidden(PlayerControlPolicy.Scope.SERIES,PlayerControlPolicy.Item.SERIES_SELECTOR))
            return "全集选集入口已隐藏；合集仍按实际可见入口判断"
        val option=controls[key] ?: return null
        val parent=when(option.item) {
            PlayerControlPolicy.Item.ALBUM_ICON,PlayerControlPolicy.Item.ALBUM_NAME,
            PlayerControlPolicy.Item.ALBUM_COUNT,PlayerControlPolicy.Item.ALBUM_ARROW -> PlayerControlPolicy.Item.ALBUM_ENTRY
            PlayerControlPolicy.Item.SERIES_SELECTOR_ARROW -> PlayerControlPolicy.Item.SERIES_SELECTOR
            PlayerControlPolicy.Item.HOT_COMMENT_EXPAND -> PlayerControlPolicy.Item.HOT_COMMENT
            else -> null
        }
        if(parent!=null && hidden(option.scope,parent))return "整个入口已隐藏，单独隐藏此项暂不产生额外效果"
        if(option.item in setOf(PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS,PlayerControlPolicy.Item.GUIDE_BUBBLES) && restore)
            return "此项不受暂停恢复控件影响"
        return null
    }
    fun status(key:String,configured:Boolean,master:Boolean,parentsReady:Boolean,availability:FeatureAvailabilityPolicy.State,
               conflict:String?,restart:Boolean):Status=when {
        availability==FeatureAvailabilityPolicy.State.UNSUPPORTED -> Status(State.UNSUPPORTED,"当前环境不支持")
        !configured -> Status(State.OFF,"")
        !master && !masterIndependent(key) -> Status(State.MASTER_OFF,"已配置 · 模块总开关关闭")
        !parentsReady -> Status(State.PARENT_OFF,"已配置 · 上级功能未启用")
        conflict!=null -> Status(State.CONFLICT,conflict)
        availability==FeatureAvailabilityPolicy.State.LOCAL -> Status(State.LOCAL,"")
        restart -> Status(State.RESTART_REQUIRED,"保存后可能需要重启红果")
        availability==FeatureAvailabilityPolicy.State.VERIFIED -> Status(State.VERIFIED,"已观察生效 · 当前配置有执行证据")
        availability==FeatureAvailabilityPolicy.State.TRIGGERED -> Status(State.TRIGGERED,"已触发 · 等待实际效果证据")
        availability==FeatureAvailabilityPolicy.State.MATCHED -> Status(State.MATCHED,"已匹配 · 等待 Hook 注册")
        availability==FeatureAvailabilityPolicy.State.MISSING -> Status(State.MISSING,"等待匹配 · 存在缺失目标")
        availability==FeatureAvailabilityPolicy.State.ERROR -> Status(State.ERROR,"执行异常 · 请导出日志")
        availability==FeatureAvailabilityPolicy.State.PARTIAL -> Status(State.CONDITIONAL,"部分适配 · 效果待验证")
        availability==FeatureAvailabilityPolicy.State.READY -> Status(State.REGISTERED,"已配置 · Hook 已注册，效果待验证")
        else -> Status(State.UNKNOWN,"已配置 · 尚未验证")
    }
}
