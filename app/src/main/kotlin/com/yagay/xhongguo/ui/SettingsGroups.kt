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
        PLAY("播放","play"), BACKGROUND("后台播放","layers"), CONTINUITY("应用内播放","layers"),
        EXTERNAL("其他应用音频","audio"), CALL("通话","audio"), FOCUS("音频焦点","audio"),
        GESTURE("手势操作","tune"), TIMELINE("进度条时间","play"), EPISODE_LABEL("集数显示","info"),
        IMMERSIVE("沉浸显示","display"), LEGACY("旧版兼容规则","layers"), CUSTOM("自定义隐藏","tune"),
        TOP("顶部导航","panel-top"), RIGHT("右侧互动控件","panel-right"), INFO("作品与作者信息","info"),
        COMMENTS("评论与弹幕","grid"), EPISODES("全集与合集入口","layers"), TRANSPORT("播放操作","play"),
        OVERLAY("画面遮罩与附加控件","display"), NAVIGATION("底部导航","panel-bottom"),
        HOME_PAGE("首页","home"), SHORTCUTS("我的 · 快捷入口","grid"), DRAWER("我的 · 侧边菜单","grid"),
        MENU_PLAY("长按菜单 · 播放设置","play"), MENU_DISPLAY("长按菜单 · 显示设置","display"),
        MENU_MODE("长按菜单 · 播放方式","layers"), MENU_SOCIAL("长按菜单 · 弹幕与互动","grid"),
        MENU_CONTENT("长按菜单 · 内容操作","grid"), DANMAKU("弹幕点击菜单","grid"), ACCOUNT("账号与会员","info"),
        ADS_VIDEO("视频广告","scan"), ADS_PROMO("推广组件","scan"), LIVE("直播内容","play"),
        ADS_MINE("我的页面推广","scan"), APPEARANCE("外观","display"), ENTRY("快捷入口","grid"),
        EXPERIMENT("实验功能","status"), DIAGNOSTIC("诊断","file"), DOWNLOAD("下载配置","file"),
        OTHER("其他设置","tune")
    }
    val sections=SettingsCatalog.sections
    val scopes=PlayerControlPolicy.Scope.entries
    private val controls=PlayerControlPolicy.options.associateBy { it.key }
    private val menuGroups=mapOf(
        Category.MENU_PLAY to setOf("RESOLUTION","SPEED","MUTE","LANDING_MUTE","SCHEDULED_STOP","SCHEDULED_STOP_OPTION"),
        Category.MENU_DISPLAY to setOf("VIDEO_ASPECT_RATIO","FILL_SCREEN","FONT_SCALE","DISPLAY_SETTINGS","CLEAR_SCREEN"),
        Category.MENU_MODE to setOf("SCREEN_MIRROR","FLOATING_WINDOW","LISTEN_MODE","SUPPORT_LISTEN_EXIT"),
        Category.MENU_SOCIAL to setOf("DANMAKU","DANMAKU_OPTION","SHARE"),
        Category.MENU_CONTENT to setOf("DOWNLOAD","SEARCH_PRODUCT","REPORT","DISLIKE","ONE_CLICK_PUBLISH")
    ).flatMap { (category,ids)->ids.map { VideoMenuPolicy.key(it) to category } }.toMap()
    fun scope(item:SettingsSchema.Item):PlayerControlPolicy.Scope? =
        controls[item.key]?.scope?.takeIf { item.page==SettingsCatalog.Page.CONTROLS }
    fun direct(item:SettingsSchema.Item):Boolean =
        item.key in setOf(PlayerControlPolicy.MASTER,AdCleanupPolicy.MASTER,VideoMenuPolicy.MASTER,"restore_controls_pause")
    private fun controlCategory(item:PlayerControlPolicy.Item):Category = when(item.name) {
        "HOT_COMMENT","HOT_COMMENT_EXPAND","DANMAKU" -> Category.COMMENTS
        "ALBUM_ENTRY","ALBUM_ICON","ALBUM_NAME","ALBUM_COUNT","ALBUM_ARROW","FULL_SERIES","SERIES_SELECTOR","SERIES_SELECTOR_ARROW" -> Category.EPISODES
        "TOP_MASK","BOTTOM_MASK","SAME_PRODUCT_HOTSPOTS" -> Category.OVERLAY
        else -> when(item.group) {
            "顶部控件" -> Category.TOP
            "右侧控件" -> Category.RIGHT
            "视频信息" -> Category.INFO
            "底部导航" -> Category.NAVIGATION
            else -> Category.TRANSPORT
        }
    }
    private fun category(item:SettingsSchema.Item):Category {
        controls[item.key]?.let { return controlCategory(it.item) }
        menuGroups[item.key]?.let { return it }
        return when {
            item.key==AdCleanupPolicy.Category.LIVE.key -> Category.LIVE
            item.key in setOf(AdCleanupPolicy.Category.FEED.key,AdCleanupPolicy.Category.STORY.key,
                AdCleanupPolicy.Category.PAUSE.key,AdCleanupPolicy.Category.END.key,AdCleanupPolicy.Category.MOTION.key) -> Category.ADS_VIDEO
            item.key in setOf(AdCleanupPolicy.Category.ICON.key,AdCleanupPolicy.Category.COIN.key,
                AdCleanupPolicy.Category.PENDANT.key,AdCleanupPolicy.Category.RED_PACKET.key) -> Category.ADS_PROMO
            item.key==AdCleanupPolicy.Category.MINE.key || item.key in AdCleanupPolicy.minePromotionKeys -> Category.ADS_MINE
            item.key=="disable_shopping_mall" -> Category.NAVIGATION
            else -> when(item.group) {
                "播放" -> Category.PLAY
                "后台播放" -> Category.BACKGROUND
                "应用内播放" -> Category.CONTINUITY
                "其他应用音频" -> Category.EXTERNAL
                "通话" -> Category.CALL
                "音频焦点" -> Category.FOCUS
                "手势" -> Category.GESTURE
                "播放时间" -> Category.TIMELINE
                "播放器界面" -> Category.EPISODE_LABEL
                "沉浸显示" -> Category.IMMERSIVE
                "原有清屏模式" -> Category.LEGACY
                "独立清理" -> Category.CUSTOM
                "首页" -> Category.HOME_PAGE
                "我的 · 快捷入口" -> Category.SHORTCUTS
                "我的 · 右侧菜单" -> Category.DRAWER
                "播放器 · 弹幕菜单" -> Category.DANMAKU
                "账号与会员" -> Category.ACCOUNT
                "外观" -> Category.APPEARANCE
                "快捷入口" -> Category.ENTRY
                "实验" -> Category.EXPERIMENT
                "诊断" -> Category.DIAGNOSTIC
                "下载" -> Category.DOWNLOAD
                else -> Category.OTHER
            }
        }
    }
    fun groupName(item:SettingsSchema.Item)=category(item).title
    fun groups(page:SettingsCatalog.Page,scope:PlayerControlPolicy.Scope,items:List<SettingsSchema.Item>):List<Group> =
        items.filter { it.page==page && !direct(it) && (scope(it)==null || scope(it)==scope) }
            .groupBy(::category).entries.sortedBy { it.key.ordinal }.map { (category,values)->
                Group(page.name+":"+(if(page==SettingsCatalog.Page.CONTROLS && values.any { scope(it)!=null })scope.prefix+":" else "")+category.name.lowercase(java.util.Locale.ROOT),
                    category.title,category.icon,values)
            }
    fun compact(item: SettingsSchema.Item): Boolean =
        item.kind != SettingsSchema.Kind.ACTION_VISIBILITY && (item.key in PlayerControlPolicy.keys || item.key in AdCleanupPolicy.keys ||
        item.key in AdCleanupPolicy.minePromotionKeys || item.key in VideoMenuPolicy.keys ||
        item.key in MineMenuPolicy.shortcuts || item.key in MineMenuPolicy.drawer)
    fun copyScope(source: PlayerControlPolicy.Scope, selected: (String) -> Boolean): Map<String, Boolean> {
        val values = PlayerControlPolicy.options.filter { it.scope == source && it.item != PlayerControlPolicy.Item.MALL_NAV }.associate { it.item to selected(it.key) }
        return PlayerControlPolicy.options.filter { it.scope != source && it.item in values }
            .associate { it.key to values.getValue(it.item) }
    }
}

/** Exactly one open page and one open group; selection/config is independent. */
internal class AccordionState {
    var page = SettingsCatalog.Page.HOME
        private set
    var group: String? = null
        private set
    var scope = PlayerControlPolicy.Scope.HOME
        private set
    fun open(page: SettingsCatalog.Page, group: String? = null) { this.page = page; this.group = group }
    fun togglePage(target: SettingsCatalog.Page) = open(if (page == target) SettingsCatalog.Page.HOME else target)
    fun toggleGroup(target: String) { group = if (group == target) null else target }
    fun selectScope(value: PlayerControlPolicy.Scope) { if (scope != value) { scope = value; group = null } }
    fun back(): Boolean {
        if (group != null) { group = null; return true }
        if (page != SettingsCatalog.Page.HOME) { open(SettingsCatalog.Page.HOME); return true }
        return false
    }
}
