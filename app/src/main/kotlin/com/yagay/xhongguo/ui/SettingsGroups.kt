package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.VideoMenuPolicy

/** Presentation only: keys, defaults and host behaviors remain in SettingsSchema/Catalog. */
internal object SettingsGroups {
    data class Group(val id:String,val title:String,val icon:String,val items:List<SettingsSchema.Item>)
    private enum class Category(val title:String,val icon:String) {
        PLAY("基本播放","play"), AUDIO("音频中断与恢复","headphones"), GESTURE("手势操作","hand"),
        SYSTEM_MEDIA("系统后台播放","headphones"), CONTINUITY("应用内持续播放","layers"), MINI("小窗与播放条","window"),
        PROGRESS("进度条隐藏","panel-bottom"), TIME("播放时间","clock"), TIME_STYLE("时间样式","clock"), EPISODE("集数显示","info"), IMMERSIVE("显示与亮度","display"),
        TOP("顶部区域","panel-top"), RIGHT("右侧区域","panel-right"), INFO("作品信息区域","info"),
        BOTTOM("底部区域","panel-bottom"), EXTRA("暂停与浮层控件","window"), LEGACY("清屏兼容设置","layers"),
        NAVIGATION("底部导航","panel-bottom"), SHORTCUTS("快捷入口","grid"), DRAWER("侧边菜单","panel-left"),
        LONG_PRESS("播放器长按菜单","menu"), DANMAKU("弹幕点击菜单","message-circle"),
        ADS_VIDEO("视频广告","shield-off"), ADS_PROMO("推广组件","megaphone"), LIVE("直播内容","radio"), ADS_MINE("我的页面推广","megaphone"),
        HOST_FEATURES("历史兼容设置","shield"), DOWNLOAD("下载与缓存","download"), APPEARANCE("模块外观与交互","palette"), ENTRY("模块入口","bell"), PANEL("设置面板","panel-bottom"), COMPATIBILITY("高级兼容设置","shield"),
        DIAGNOSTIC("诊断","scan"), COMMON("常用功能","home"), CLEANUP_MASTER("控件隐藏","panel-right"), ADS_MASTER("广告与推广","shield-off"), OTHER("未分类","status")
    }
    val sections=SettingsCatalog.sections
    val scopes=PlayerControlPolicy.Scope.entries
    private val controls=PlayerControlPolicy.options.associateBy { it.key }
    private val extraControls=setOf(PlayerControlPolicy.Item.PAUSE_ICON,PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS,PlayerControlPolicy.Item.GUIDE_BUBBLES)
    fun scope(item:SettingsSchema.Item):PlayerControlPolicy.Scope? =
        controls[item.key]?.scope?.takeIf { item.page==SettingsCatalog.Page.CONTROLS }
    fun direct(item:SettingsSchema.Item):Boolean =
        item.page==SettingsCatalog.Page.TOOLS ||
        item.key in setOf(PlayerControlPolicy.MASTER,AdCleanupPolicy.MASTER,AdCleanupPolicy.Category.LIVE.key,"restore_controls_pause")
    private fun controlCategory(item:PlayerControlPolicy.Item):Category = when {
        item in extraControls -> Category.EXTRA
        item==PlayerControlPolicy.Item.TOP_MASK -> Category.TOP
        item==PlayerControlPolicy.Item.BOTTOM_MASK -> Category.BOTTOM
        item==PlayerControlPolicy.Item.PROGRESS -> Category.PROGRESS
        else -> when(item.section) {
            PlayerControlPolicy.Section.TOP -> Category.TOP
            PlayerControlPolicy.Section.RIGHT -> Category.RIGHT
            PlayerControlPolicy.Section.INFO -> Category.INFO
            PlayerControlPolicy.Section.NAVIGATION -> Category.NAVIGATION
            PlayerControlPolicy.Section.PLAYBACK -> Category.BOTTOM
        }
    }
    private fun category(item:SettingsSchema.Item):Category {
        val key=item.key
        controls[key]?.let { return controlCategory(it.item) }
        return when {
            key=="master_on" -> Category.COMMON
            key==PlayerControlPolicy.MASTER || key=="restore_controls_pause" -> Category.CLEANUP_MASTER
            key==AdCleanupPolicy.MASTER -> Category.ADS_MASTER
            key==VideoMenuPolicy.MASTER || key in VideoMenuPolicy.keys -> Category.LONG_PRESS
            key in com.yagay.xhongguo.DanmakuMenuPolicy.keys -> Category.DANMAKU
            key==AdCleanupPolicy.Category.LIVE.key -> Category.LIVE
            key in setOf(AdCleanupPolicy.Category.FEED.key,AdCleanupPolicy.Category.STORY.key,
                AdCleanupPolicy.Category.PAUSE.key,AdCleanupPolicy.Category.END.key,AdCleanupPolicy.Category.MOTION.key) -> Category.ADS_VIDEO
            key in setOf(AdCleanupPolicy.Category.ICON.key,AdCleanupPolicy.Category.COIN.key,
                AdCleanupPolicy.Category.PENDANT.key,AdCleanupPolicy.Category.RED_PACKET.key) -> Category.ADS_PROMO
            key==AdCleanupPolicy.Category.MINE.key || key in AdCleanupPolicy.minePromotionKeys -> Category.ADS_MINE
            key==PlayerControlPolicy.NAVIGATION_MASTER || key in PlayerControlPolicy.navigationKeys || key==com.yagay.xhongguo.SettingsConsolidation.MALL -> Category.NAVIGATION
            key=="hide_mine_shortcuts" || key in MineMenuPolicy.shortcuts -> Category.SHORTCUTS
            key=="hide_mine_drawer" || key in MineMenuPolicy.drawer -> Category.DRAWER
            key in setOf(com.yagay.xhongguo.SettingsKeys.LEGACY_CLEAR_SCREEN,com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR) -> Category.LEGACY
            key==com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS -> Category.PROGRESS
            key in com.yagay.xhongguo.TimelinePreferences.keys -> Category.TIME_STYLE
            key in setOf("timeline_enabled","timeline_home","timeline_series") -> Category.TIME
            key=="series_current_episode_label" -> Category.EPISODE
            key=="status_bar" || key==com.yagay.xhongguo.SettingsKeys.HIDE_SYSTEM_NAVIGATION -> Category.IMMERSIVE
            key in setOf(com.yagay.xhongguo.SettingsKeys.DISABLE_DOUBLE_TAP,com.yagay.xhongguo.VideoGesturePolicy.REVEAL,com.yagay.xhongguo.VideoGesturePolicy.MENU,"top_zone","pull_refresh") -> Category.GESTURE
            key.startsWith("audio_") -> Category.AUDIO
            key=="system_media_playback" -> Category.SYSTEM_MEDIA
            key.startsWith("mini_") -> Category.MINI
            item.page==SettingsCatalog.Page.PLAYER -> Category.PLAY
            item.page==SettingsCatalog.Page.BACKGROUND -> Category.CONTINUITY
            item.page==SettingsCatalog.Page.DISPLAY -> Category.IMMERSIVE
            item.page==SettingsCatalog.Page.TOOLS -> Category.DIAGNOSTIC
            key.startsWith("download_limit_") -> Category.DOWNLOAD
            key in setOf("vip_unlock","vip_icon") -> Category.HOST_FEATURES
            key in setOf("ui_theme","ui_density","ui_color","ui_custom_rgb",com.yagay.xhongguo.PanelPreferences.POSITION) -> Category.APPEARANCE
            key==com.yagay.xhongguo.PanelPreferences.STATUS -> Category.DIAGNOSTIC
            key in setOf("auto_hide_unsupported","show_unsupported","show_experimental") -> Category.COMPATIBILITY
            key in setOf("notification_menu","video_longpress_settings") -> Category.ENTRY
            key in com.yagay.xhongguo.PanelPreferences.keys -> Category.PANEL
            else -> Category.OTHER
        }
    }
    fun groupName(item:SettingsSchema.Item)=category(item).title
    private fun itemOrder(item:SettingsSchema.Item):Int=when(item.key) {
        PlayerControlPolicy.NAVIGATION_MASTER,VideoMenuPolicy.MASTER,"hide_mine_shortcuts","hide_mine_drawer",
        com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE -> -30
        "disable_shopping_mall" -> 30
        "series_current_episode_label" -> 30
        "pull_refresh" -> -10
        in SettingsCatalog.progressKeys -> -20
        com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS -> -10
        "timeline_enabled" -> 0
        "timeline_home","timeline_series" -> 1
        else -> 10
    }
    fun groups(page:SettingsCatalog.Page,scope:PlayerControlPolicy.Scope,items:List<SettingsSchema.Item>):List<Group> =
        items.filter { it.page==page && !direct(it) && (scope(it)==null || scope(it)==scope) }
            .groupBy(::category).entries.sortedBy { it.key.ordinal }.map { (category,values)->
                Group(page.name+":"+(if(page==SettingsCatalog.Page.CONTROLS && values.any { scope(it)!=null })scope.prefix+":" else "")+category.name.lowercase(java.util.Locale.ROOT),
                    category.title,category.icon,values.sortedBy(::itemOrder))
            }
    // Short sections are always visible; large cleanup lists use one accordion.
    fun collapsible(page:SettingsCatalog.Page,group:Group):Boolean = when(page) {
        SettingsCatalog.Page.TOOLS -> false
        SettingsCatalog.Page.BACKGROUND -> false
        SettingsCatalog.Page.MODULE -> !group.id.endsWith(":host_features") && group.items.size>1
        SettingsCatalog.Page.DISPLAY -> !group.id.endsWith(":episode") && !group.id.endsWith(":time_style") && !group.id.endsWith(":immersive")
        SettingsCatalog.Page.PLAYER,SettingsCatalog.Page.CONTROLS,SettingsCatalog.Page.ADS,SettingsCatalog.Page.CONTENT -> true
        else -> true
    }
    fun sectionLabel(page:SettingsCatalog.Page,g:Group):String=when(page) {
        SettingsCatalog.Page.CONTENT -> if(g.id.endsWith(":shortcuts") || g.id.endsWith(":drawer"))"我的页面" else "首页与导航"
        SettingsCatalog.Page.MODULE -> if(g.id.endsWith(":host_features"))"" else "模块设置"
        SettingsCatalog.Page.ADS -> "广告与推广"
        else -> ""
    }
    fun summary(g:Group):String=when(g.id.substringAfterLast(':')) {
        "play" -> "画质、倍速、滑动切集"
        "audio" -> "前后台播放的音频中断与恢复"
        "gesture" -> "双击、顶部下滑、首页下拉刷新"
        "continuity" -> "播放模式、自动暂停与停止保护"
        "mini" -> "小窗比例、播放条主题与回退"
        "progress" -> "首页、全集及兼容设置"
        "time" -> "显示时间与适用页面"
        "time_style" -> "位置、字体、颜色与显示时机"
        "episode" -> "选集入口显示当前集数"
        "immersive" -> "状态栏、系统导航条、亮度保护"
        "navigation" -> "底部标签、商城与消息提示"
        "extra" -> "暂停图标、搜同款浮层"
        "shortcuts" -> "我的页面快捷功能"
        "drawer" -> "我的页面侧边菜单"
        "long_press" -> "原生长按菜单项目"
        "danmaku" -> "弹幕点击操作"
        "host_features" -> "历史会员配置，效果待验证"
        "download" -> "下载数量与缓存上限"
        "panel" -> "面板位置、高度、遮罩、密度及拖动"
        "compatibility" -> "不支持及实验性功能的显示策略"
        "diagnostic" -> "功能检测与兼容状态"
        "appearance" -> "主题、密度、配色"
        "entry" -> "通知栏与长按菜单入口"
        else -> ""
    }
    fun subsection(group:Group,item:SettingsSchema.Item):String=when(group.id.substringAfterLast(':')) {
        "audio" -> when { item.key.startsWith("audio_external_")->"其他应用音频";item.key.startsWith("audio_call_")->"通话";else->"音频焦点" }
        "progress" -> if(item.key==com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS)"旧版兼容" else "页面进度条"
        "continuity" -> if(item.key=="app_playback_mode")"播放模式" else "播放保护"
        "long_press" -> if(item.key==VideoMenuPolicy.MASTER) "" else menuSection(item.key)
        else -> ""
    }
    fun counted(items:List<SettingsSchema.Item>):List<SettingsSchema.Item> = items.filter { item ->
        (countable(item) || item.key==com.yagay.xhongguo.SettingsConsolidation.MALL) && !isGroupMaster(item,items) &&
            item.key !in setOf(PlayerControlPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER,AdCleanupPolicy.MASTER,VideoMenuPolicy.MASTER,"hide_mine_shortcuts","hide_mine_drawer",com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE,com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS)
    }
    /** Independent actions share a visual category but are not part of its batch or master. */
    fun timelineStyle(group:Group)=group.id.endsWith(":time_style")
    fun independentTail(item:SettingsSchema.Item)=item.key==com.yagay.xhongguo.SettingsConsolidation.MALL
    fun trailingDirect(item:SettingsSchema.Item)=item.key==AdCleanupPolicy.Category.LIVE.key
    fun path(item:SettingsSchema.Item):String=listOf(item.page.title,groupName(item)).distinct().joinToString(" · ")
    fun countable(item:SettingsSchema.Item)=compact(item) ||
        item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE
    fun isGroupMaster(item:SettingsSchema.Item,items:List<SettingsSchema.Item>)=items.any { item.key in it.parents } ||
        item.key==com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE
    fun favorite(item:SettingsSchema.Item):Boolean =
        item.key!="master_on" && !AdCleanupPolicy.isAdSetting(item.key) && !PlayerControlPolicy.isSetting(item.key) &&
        item.kind in setOf(SettingsSchema.Kind.SWITCH,SettingsSchema.Kind.SPEED_MODE,SettingsSchema.Kind.DOWNLOAD_MODE,
            SettingsSchema.Kind.QUALITY_MODE,SettingsSchema.Kind.MODE)
    fun modeRelevant(key:String,mode:Int,fallback:Boolean):Boolean=when(key) {
        "mini_window_ratio","mini_fallback_bar" -> mode==3
        "mini_audio_bar_theme" -> mode==2 || (mode==3 && fallback)
        "continuity_protect_unknown_pause","continuity_protect_unknown_stop" -> mode!=0
        else -> true
    }
    // Subheadings within the expanded long-press list, not additional accordion layers.
    fun menuSection(key:String):String = when(key) {
        in setOf("RESOLUTION","SPEED","MUTE","LANDING_MUTE","SCHEDULED_STOP","SCHEDULED_STOP_OPTION").map(VideoMenuPolicy::key) -> "播放设置"
        in setOf("VIDEO_ASPECT_RATIO","FILL_SCREEN","FONT_SCALE","DISPLAY_SETTINGS","CLEAR_SCREEN").map(VideoMenuPolicy::key) -> "画面显示"
        in setOf("SCREEN_MIRROR","FLOATING_WINDOW","LISTEN_MODE","SUPPORT_LISTEN_EXIT").map(VideoMenuPolicy::key) -> "播放方式"
        in setOf("DANMAKU","DANMAKU_OPTION","SHARE").map(VideoMenuPolicy::key) -> "弹幕与互动"
        else -> "内容操作"
    }
    fun compact(item: SettingsSchema.Item): Boolean =
        item.kind == SettingsSchema.Kind.SWITCH && item.key !in setOf(AdCleanupPolicy.Category.LIVE.key,PlayerControlPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER,AdCleanupPolicy.MASTER) && (item.key in PlayerControlPolicy.keys || item.key in AdCleanupPolicy.keys ||
        item.key in AdCleanupPolicy.minePromotionKeys || item.key in VideoMenuPolicy.keys ||
        item.key in MineMenuPolicy.shortcuts || item.key in MineMenuPolicy.drawer ||
        item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE)
    fun copyScope(source:PlayerControlPolicy.Scope,selected:(String)->Boolean):Map<String,Boolean> =
        com.yagay.xhongguo.SettingsConsolidation.copyScope(source,selected)
}

/** Exactly one open page and one open group; selection/config is independent. */
internal class AccordionState {
    var page = SettingsCatalog.Page.HOME
        private set
    private val expansion=SingleExpandedGroup()
    val group: String? get()=expansion.group
    var scope = PlayerControlPolicy.Scope.HOME
        private set
    fun open(page: SettingsCatalog.Page, group: String? = null) { this.page = SettingsCatalog.canonical(page); expansion.restore(group) }
    fun togglePage(target: SettingsCatalog.Page) = open(if (page == target) SettingsCatalog.Page.HOME else target)
    fun toggleGroup(target: String) { expansion.toggle(target) }
    fun selectScope(value: PlayerControlPolicy.Scope) { if (scope != value) { scope = value; expansion.restore(null) } }
    fun back(): Boolean {
        if (group != null) { expansion.restore(null); return true }
        if (page != SettingsCatalog.Page.HOME) { open(SettingsCatalog.parent(page)); return true }
        return false
    }
}
