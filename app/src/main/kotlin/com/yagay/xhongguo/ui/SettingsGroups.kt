package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.VideoMenuPolicy
import com.yagay.xhongguo.SurfaceAllowlist

/** Presentation only: keys, defaults and host behaviors remain in SettingsSchema/Catalog. */
internal object SettingsGroups {
    data class Group(val id:String,val title:String,val icon:String,val items:List<SettingsSchema.Item>)
    private enum class Category(val title:String,val icon:String) {
        PLAY("基本播放","play"), AUDIO("音频中断与恢复","audio"), GESTURE("手势操作","tune"),
        SYSTEM_MEDIA("系统后台播放","audio"), CONTINUITY("应用内持续播放","layers"), MINI("小窗与播放条","display"),
        PROGRESS("进度条隐藏","play"), TIME("播放时间","play"), TIME_STYLE("时间样式","tune"), EPISODE("集数显示","info"), IMMERSIVE("显示与亮度","display"),
        TOP_TABS("首页顶部分类","panel-top"), TOP("顶部工具","panel-top"), RIGHT("右侧区域","panel-right"), INFO("作品信息区域","info"),
        BOTTOM("底部区域","panel-bottom"), EXTRA("视频标签与推广控件","display"), PAUSE("暂停图标","display"), LEGACY("清屏兼容设置","layers"),
        NAVIGATION("底部导航","panel-bottom"), NAVIGATION_TOOLS("导航附加功能","grid"), SHORTCUTS("快捷入口","grid"), DRAWER("侧边菜单","panel-right"),
        OFFICIAL_SETTINGS("设置页面清理","tune"),
        LONG_PRESS("播放器长按菜单","grid"), DANMAKU("弹幕点击菜单","grid"),
        FEED_FILTERS("刷剧内容过滤","play"), ADS_VIDEO("视频广告","scan"), ADS_PROMO("推广组件","scan"), LIVE("直播内容","play"), ADS_MINE("我的页面推广","scan"),
        HOST_FEATURES("红果功能","grid"), APPEARANCE("模块外观","display"), ENTRY("模块入口","grid"),
        DIAGNOSTIC("诊断","file"), COMMON("常用功能","home"), CLEANUP_MASTER("控件隐藏","panel-right"), ADS_MASTER("广告与推广","scan"), OTHER("未分类","status")
    }
    val sections=SettingsCatalog.sections
    val scopes=PlayerControlPolicy.Scope.entries
    private val controls=PlayerControlPolicy.options.associateBy { it.key }
    // These two lists share one stored mode per region, but only the current playback scope is rendered.
    val sharedScopeModes=setOf(SurfaceAllowlist.Region.RIGHT.mode,SurfaceAllowlist.Region.EXTRAS.mode)
    fun scope(item:SettingsSchema.Item):PlayerControlPolicy.Scope? {
        if(item.page!=SettingsCatalog.Page.CONTROLS)return null
        val key=SurfaceAllowlist.legacy(item.key)
        return if(com.yagay.xhongguo.HomeCategoryPolicy.isDynamic(key) ||
            SurfaceAllowlist.region(item.key)==SurfaceAllowlist.Region.TOP) PlayerControlPolicy.Scope.HOME
        else controls[key]?.scope
    }
    fun direct(item:SettingsSchema.Item):Boolean =
        item.page==SettingsCatalog.Page.TOOLS ||
        item.key in setOf(PlayerControlPolicy.MASTER,AdCleanupPolicy.MASTER,AdCleanupPolicy.Category.LIVE.key,"restore_controls_pause")
    private fun controlCategory(item:PlayerControlPolicy.Item):Category = when {
        item==PlayerControlPolicy.Item.PAUSE_ICON -> Category.PAUSE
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
        (SurfaceAllowlist.region(key) ?: SurfaceAllowlist.region(SurfaceAllowlist.key(key)))?.let { region ->
            return when(region) {
                SurfaceAllowlist.Region.VIDEO -> Category.LONG_PRESS
                SurfaceAllowlist.Region.BOTTOM -> Category.NAVIGATION
                SurfaceAllowlist.Region.SHORTCUTS -> Category.SHORTCUTS
                SurfaceAllowlist.Region.DRAWER -> Category.DRAWER
                SurfaceAllowlist.Region.TOP -> Category.TOP_TABS
                SurfaceAllowlist.Region.RIGHT -> Category.RIGHT
                SurfaceAllowlist.Region.EXTRAS -> Category.EXTRA
            }
        }
        if(independentNavigation(item))return Category.NAVIGATION_TOOLS
        controls[key]?.let { return controlCategory(it.item) }
        return when {
            key=="master_on" -> Category.COMMON
            key==PlayerControlPolicy.MASTER || key=="restore_controls_pause" -> Category.CLEANUP_MASTER
            key==AdCleanupPolicy.MASTER -> Category.ADS_MASTER
            key==VideoMenuPolicy.MASTER || key in VideoMenuPolicy.keys -> Category.LONG_PRESS
            key in com.yagay.xhongguo.DanmakuMenuPolicy.keys -> Category.DANMAKU
            key==AdCleanupPolicy.Category.LIVE.key -> Category.LIVE
            key in setOf(AdCleanupPolicy.Category.MINI_GAME.key,AdCleanupPolicy.Category.PUGC.key,
                AdCleanupPolicy.Category.TYPES.key,AdCleanupPolicy.Category.TAGS.key) -> Category.FEED_FILTERS
            key in setOf(AdCleanupPolicy.Category.SPLASH.key,AdCleanupPolicy.Category.LANDING.key,
                AdCleanupPolicy.Category.IMMERSIVE.key,AdCleanupPolicy.Category.GAME_LIVE.key,
                AdCleanupPolicy.Category.REWARD_LINK.key) -> Category.ADS_VIDEO
            key==AdCleanupPolicy.Category.COMMENT_PROMO.key -> Category.ADS_PROMO
            key in setOf(AdCleanupPolicy.Category.FEED.key,AdCleanupPolicy.Category.STORY.key,
                AdCleanupPolicy.Category.PAUSE.key,AdCleanupPolicy.Category.END.key,AdCleanupPolicy.Category.MOTION.key) -> Category.ADS_VIDEO
            key in setOf(AdCleanupPolicy.Category.ICON.key,AdCleanupPolicy.Category.COIN.key,
                AdCleanupPolicy.Category.PENDANT.key,AdCleanupPolicy.Category.RED_PACKET.key,
                AdCleanupPolicy.Category.BOTTOM_PROMO.key,AdCleanupPolicy.Category.PENDANT_COUPON.key) -> Category.ADS_PROMO
            key in setOf(AdCleanupPolicy.Category.MINE.key,AdCleanupPolicy.Category.MINE_CAROUSEL.key) || key in AdCleanupPolicy.minePromotionKeys -> Category.ADS_MINE
            key==PlayerControlPolicy.NAVIGATION_MASTER || key in PlayerControlPolicy.navigationKeys -> Category.NAVIGATION
            key=="hide_mine_shortcuts" || key in MineMenuPolicy.shortcuts -> Category.SHORTCUTS
            key=="hide_mine_drawer" || key in MineMenuPolicy.drawer -> Category.DRAWER
            key==com.yagay.xhongguo.OfficialSettingsCleanupPolicy.MASTER || com.yagay.xhongguo.OfficialSettingsCleanupPolicy.isDynamic(key) -> Category.OFFICIAL_SETTINGS
            key in setOf(com.yagay.xhongguo.SettingsKeys.LEGACY_CLEAR_SCREEN,com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR) -> Category.LEGACY
            key==com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS -> Category.PROGRESS
            key in com.yagay.xhongguo.TimelinePreferences.keys -> Category.TIME_STYLE
            key in setOf("timeline_enabled","timeline_home","timeline_series") -> Category.TIME
            key=="series_current_episode_label" -> Category.EPISODE
            key=="status_bar" || key==com.yagay.xhongguo.SettingsKeys.HIDE_SYSTEM_NAVIGATION -> Category.IMMERSIVE
            key in com.yagay.xhongguo.VideoGesturePolicy.keys || key in setOf(com.yagay.xhongguo.VideoGesturePolicy.MENU,"top_zone","pull_refresh","landscape_reverse_rotation") -> Category.GESTURE
            key.startsWith("audio_") -> Category.AUDIO
            key=="system_media_playback" -> Category.SYSTEM_MEDIA
            key.startsWith("mini_") -> Category.MINI
            item.page==SettingsCatalog.Page.PLAYER -> Category.PLAY
            item.page==SettingsCatalog.Page.BACKGROUND -> Category.CONTINUITY
            item.page==SettingsCatalog.Page.DISPLAY -> Category.IMMERSIVE
            item.page==SettingsCatalog.Page.TOOLS -> Category.DIAGNOSTIC
            key in setOf(com.yagay.xhongguo.SettingsKeys.BLOCK_HOST_HOTFIX,"vip_unlock","vip_icon","download_limit_unlimit","download_limit_values") -> Category.HOST_FEATURES
            key in setOf("ui_theme","ui_density","ui_color","ui_custom_rgb") -> Category.APPEARANCE
            key in setOf("notification_menu","video_longpress_settings") || key in com.yagay.xhongguo.PanelPreferences.keys -> Category.ENTRY
            else -> Category.OTHER
        }
    }
    fun groupName(item:SettingsSchema.Item)=category(item).title
    private fun itemOrder(item:SettingsSchema.Item):Int=when(item.key) {
        PlayerControlPolicy.NAVIGATION_MASTER,VideoMenuPolicy.MASTER,"hide_mine_shortcuts","hide_mine_drawer",com.yagay.xhongguo.OfficialSettingsCleanupPolicy.MASTER,
        com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE -> -30
        "disable_shopping_mall" -> 30
        "series_current_episode_label" -> 30
        com.yagay.xhongguo.VideoGesturePolicy.PORTRAIT -> -30
        com.yagay.xhongguo.VideoGesturePolicy.LANDSCAPE -> -29
        "landscape_reverse_rotation" -> -28
        "pull_refresh" -> -10
        in SettingsCatalog.progressKeys -> -20
        com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS -> -10
        "timeline_enabled" -> 0
        "timeline_home","timeline_series" -> 1
        in SurfaceAllowlist.modes -> -40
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
        SettingsCatalog.Page.CONTENT -> if(g.id.endsWith(":shortcuts") || g.id.endsWith(":drawer") || g.id.endsWith(":official_settings"))"我的页面" else "首页与导航"
        SettingsCatalog.Page.MODULE -> if(g.id.endsWith(":host_features"))"" else "模块设置"
        SettingsCatalog.Page.ADS -> "广告与推广"
        else -> ""
    }
    fun summary(g:Group):String=when(g.id.substringAfterLast(':')) {
        "play" -> "播放与下载画质、倍速、滑动切集"
        "audio" -> "前后台播放的音频中断与恢复"
        "gesture" -> "双击、顶部下滑、首页下拉刷新"
        "continuity" -> "播放模式、自动暂停与停止保护"
        "mini" -> "小窗比例、播放条主题与回退"
        "progress" -> "首页、全集及兼容设置"
        "time" -> "显示时间与适用页面"
        "time_style" -> "位置、字体、颜色与显示时机"
        "episode" -> "选集入口显示当前集数"
        "immersive" -> "状态栏、系统导航条、亮度保护"
        "navigation" -> "首页、剧场、我的入口"
        "navigation_tools" -> "商城与消息红点 · 独立于黑白名单"
        "top_tabs" -> "合集、推荐及动态发现的首页分类"
        "top" -> "菜单、搜索、倍速及遮罩 · 独立隐藏"
        "extra" -> "分类标签、首发标识、搜同款与功能引导"
        "pause" -> "暂停图标 · 独立隐藏"
        "shortcuts" -> "我的页面快捷功能"
        "drawer" -> "我的页面侧边菜单"
        "official_settings" -> "官方设置列表 · 进入官方设置后动态发现"
        "long_press" -> "原生长按菜单项目"
        "danmaku" -> "弹幕点击操作"
        "host_features" -> "官方热更新、会员、下载数量限制"
        "appearance" -> "主题、密度、配色"
        "entry" -> "通知栏与长按菜单入口"
        else -> ""
    }
    fun subsection(group:Group,item:SettingsSchema.Item):String=if(item.key in SurfaceAllowlist.modes)
        "" else when(group.id.substringAfterLast(':')) {
        "audio" -> when { item.key.startsWith("audio_external_")->"其他应用音频";item.key.startsWith("audio_call_")->"通话";else->"音频焦点" }
        "progress" -> if(item.key==com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS)"旧版兼容" else "页面进度条"
        "continuity" -> if(item.key=="app_playback_mode")"播放模式" else "播放保护"
        "long_press" -> if(item.key==VideoMenuPolicy.MASTER) "" else menuSection(SurfaceAllowlist.legacy(item.key))
        else -> ""
    }
    fun counted(items:List<SettingsSchema.Item>):List<SettingsSchema.Item> = items.filter { item ->
        (countable(item) || item.key==com.yagay.xhongguo.SettingsConsolidation.MALL) && !isGroupMaster(item,items) &&
            item.key !in setOf(PlayerControlPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER,AdCleanupPolicy.MASTER,VideoMenuPolicy.MASTER,"hide_mine_shortcuts","hide_mine_drawer",com.yagay.xhongguo.OfficialSettingsCleanupPolicy.MASTER,com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE,com.yagay.xhongguo.SettingsKeys.LEGACY_HIDE_PROGRESS)
    }
    fun timelineStyle(group:Group)=group.id.endsWith(":time_style")
    fun independentNavigation(item:SettingsSchema.Item)=item.key in setOf(
        com.yagay.xhongguo.SettingsConsolidation.MALL,
        PlayerControlPolicy.Option(PlayerControlPolicy.Scope.HOME,PlayerControlPolicy.Item.RED_DOT).key)
    fun trailingDirect(item:SettingsSchema.Item)=item.key==AdCleanupPolicy.Category.LIVE.key
    fun path(item:SettingsSchema.Item):String=listOf(item.page.title,groupName(item)).distinct().joinToString(" · ")
    fun countable(item:SettingsSchema.Item)=compact(item) ||
        item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE
    fun isGroupMaster(item:SettingsSchema.Item,items:List<SettingsSchema.Item>)=items.any { item.key in it.parents } ||
        item.key==com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE
    fun favorite(item:SettingsSchema.Item):Boolean =
        item.key!="master_on" && SurfaceAllowlist.region(item.key)==null && SurfaceAllowlist.region(SurfaceAllowlist.key(item.key))==null && !AdCleanupPolicy.isAdSetting(item.key) && !PlayerControlPolicy.isSetting(item.key) &&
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
        item.kind == SettingsSchema.Kind.SWITCH && (item.key.startsWith(SurfaceAllowlist.PREFIX) || item.key !in setOf(AdCleanupPolicy.Category.LIVE.key,PlayerControlPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER,AdCleanupPolicy.MASTER) && (item.key in PlayerControlPolicy.keys || com.yagay.xhongguo.HomeCategoryPolicy.isDynamic(item.key) || item.key in AdCleanupPolicy.keys ||
        item.key in AdCleanupPolicy.minePromotionKeys || item.key in VideoMenuPolicy.keys || VideoMenuPolicy.isDynamic(item.key) ||
        item.key in MineMenuPolicy.shortcuts || item.key in MineMenuPolicy.drawer || com.yagay.xhongguo.OfficialSettingsCleanupPolicy.isDynamic(item.key) ||
        item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE))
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
