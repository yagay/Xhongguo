package com.yagay.xhongguo

/** Independent opt-in view cleanup, separate from legacy full-screen cleanup. */
internal object PlayerControlPolicy {
    const val MASTER = "player_controls_custom"
    enum class Scope(val prefix: String, val title: String) { HOME("home", "首页刷剧"), SERIES("series", "全集播放") }
    enum class Item(val label: String, val group: String, val home: Boolean, val series: Boolean) {
        MENU("左上角菜单", "顶部控件", true, false),
        ALBUM_TAB("合集", "顶部控件", true, false),
        FOLLOW_TAB("关注", "顶部控件", true, false),
        COMIC_TAB("漫剧", "顶部控件", true, false),
        REAL_TAB("真人剧", "顶部控件", true, false),
        RECOMMEND_TAB("推荐", "顶部控件", true, false),
        SEARCH("搜索按钮", "顶部控件", true, false),
        SPEED_ENTRY("顶部倍速按钮", "顶部控件", true, true),
        SERIES_BACK("左上角返回按钮", "顶部控件", false, true),
        SERIES_EPISODE("顶部集数", "顶部控件", false, true),
        SERIES_MORE("右上角三点菜单", "顶部控件", false, true),
        COLLECT("收藏按钮及其数字", "右侧控件", true, true),
        COLLECT_COUNT("收藏数量", "右侧控件", true, true),
        COMMENT("评论按钮及其数字", "右侧控件", true, true),
        COMMENT_COUNT("评论数量", "右侧控件", true, true),
        LIKE("点赞按钮及其数字", "右侧控件", true, true),
        LIKE_COUNT("点赞数量", "右侧控件", true, true),
        SHARE("分享按钮", "右侧控件", true, true),
        SHARE_LABEL("分享文字", "右侧控件", true, true),
        AUTHOR_CARD("作者头像与关注加号", "右侧控件", true, true),
        AUTHOR_AVATAR("作者头像", "右侧控件", true, true),
        AUTHOR_FOLLOW("作者关注按钮", "右侧控件", true, true),
        PREMIERE("红果首发标识", "视频信息", true, true),
        AUTHOR_NAME("作者名称", "视频信息", true, true),
        TITLE("短剧标题", "视频信息", true, true),
        TAGS("分类标签", "视频信息", true, true),
        ACTORS("演员信息", "视频信息", true, true),
        EPISODE("集数信息", "视频信息", true, true),
        DESCRIPTION("剧情介绍", "视频信息", true, true),
        HOT_COMMENT("热评信息", "视频信息", true, true),
        HOT_COMMENT_EXPAND("热评展开按钮", "视频信息", true, true),
        AI_DECLARATION("AI 生成声明", "视频信息", true, true),
        EXPAND("展开按钮", "视频信息", true, true),
        DANMAKU("发弹幕按钮", "播放控件", true, true),
        PAUSE_ICON("暂停播放图标", "播放控件", true, true),
        SAME_PRODUCT_HOTSPOTS("搜同款热点", "播放控件", true, true),
        ALBUM_ENTRY("底部合集入口", "播放控件", true, true),
        ALBUM_ICON("合集图标", "播放控件", true, true),
        ALBUM_NAME("合集名称", "播放控件", true, true),
        ALBUM_COUNT("合集更新集数", "播放控件", true, true),
        ALBUM_ARROW("合集箭头", "播放控件", true, true),
        FULL_SERIES("全集入口", "播放控件", true, false),
        WATCH_FULLSCREEN("全屏观看按钮", "播放控件", true, true),
        SERIES_SELECTOR("底部选集入口", "播放控件", false, true),
        SERIES_SELECTOR_ARROW("选集展开箭头", "播放控件", false, true),
        CLEAR_SCREEN_ENTRY("清屏按钮", "播放控件", true, true),
        PROGRESS("视频进度条", "播放控件", true, true),
        TOP_MASK("顶部渐变遮罩", "播放控件", true, true),
        BOTTOM_MASK("底部渐变遮罩", "播放控件", true, true),
        HOME_NAV("首页", "底部导航", true, false),
        THEATER_NAV("剧场", "底部导航", true, false),
        MALL_NAV("商城", "底部导航", true, false),
        MINE_NAV("我的", "底部导航", true, false),
        RED_DOT("消息红点", "底部导航", true, false)
    }
    data class Option(val scope: Scope, val item: Item) {
        val key get() = "player_control_" + scope.prefix + "_" + item.name.lowercase(java.util.Locale.ROOT)
    }
    val options = Scope.entries.flatMap { scope -> Item.entries.filter { if (scope == Scope.HOME) it.home else it.series }.map { Option(scope, it) } }
    val keys = options.map { it.key }.toSet()
    fun isSetting(key: String) = key == MASTER || key in keys ||
        key in setOf(SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, SettingsKeys.LEGACY_HIDE_PROGRESS, "restore_controls_pause")
    val authorGroups=Scope.entries.associate { scope ->
        Option(scope,Item.AUTHOR_CARD).key to setOf(Option(scope,Item.AUTHOR_AVATAR).key,Option(scope,Item.AUTHOR_FOLLOW).key)
    }
    val authorAliases=authorGroups.values.flatten().toSet()
    fun authorHidden(key:String,read:(String)->Boolean)=read(key) || authorGroups[key].orEmpty().any(read)
    fun selected(read: (String) -> Boolean): Set<Option> =
        if (read(MASTER)) options.filter { it.key !in authorAliases &&
            (if(it.item==Item.AUTHOR_CARD)authorHidden(it.key,read) else read(it.key)) }.toSet() else emptySet()
    fun description(item: Item): String = when (item) {
        Item.SERIES_BACK -> "仅隐藏返回图标，保留系统返回键和返回手势"
        Item.SERIES_EPISODE -> "仅隐藏标题栏集数，不影响实际集数和选集"
        Item.SERIES_MORE -> "仅隐藏三点菜单入口，保留长按菜单与其设置"
        Item.SPEED_ENTRY -> "仅隐藏顶部原生倍速入口，不改变播放倍速或长按菜单"
        Item.AUTHOR_CARD -> "统一隐藏右侧作者头像、关注加号及已关注图标，不改变关注状态；自动收紧右侧控件"
        Item.AUTHOR_AVATAR, Item.AUTHOR_FOLLOW -> "旧版设置键，统一迁移到作者头像与关注加号"
        Item.AUTHOR_NAME -> "仅隐藏原生作者信息，不影响剧名或作者账号"
        Item.ALBUM_ENTRY -> "仅隐藏合集入口，保留同层进度条及其他控件"
        Item.ALBUM_NAME, Item.ALBUM_COUNT -> "支持独立文字及可确认的合集组合文本，保留其他内容"
        Item.ALBUM_ICON, Item.ALBUM_ARROW -> "仅隐藏可独立识别的合集图标或箭头；合并绘制时保留"
        Item.SHARE_LABEL -> "仅隐藏分享文字，不影响分享按钮"
        Item.HOT_COMMENT -> "仅隐藏热评容器，不影响评论列表或弹幕"
        Item.AI_DECLARATION -> "仅隐藏本机播放页的 AI 生成声明文字；不修改作品标记、其他作者声明或发布数据"
        Item.HOT_COMMENT_EXPAND -> "仅匹配热评内独立展开文字，合并渲染时保留"
        Item.WATCH_FULLSCREEN -> "仅匹配明确的全屏观看入口，不改变视频尺寸"
        Item.SERIES_SELECTOR -> "仅隐藏全集底部选集入口，保留进度条及其他入口"
        Item.SERIES_SELECTOR_ARROW -> "仅隐藏独立且有明确语义的选集箭头，合并渲染时保留"
        Item.CLEAR_SCREEN_ENTRY -> "仅匹配明确标记为清屏的原生按钮，待真机确认"
        Item.SAME_PRODUCT_HOTSPOTS -> "清理暂停播放时的搜同款圆点、搜索标签及点击区域；不受暂停恢复控件设置影响"
        Item.DANMAKU -> "仅隐藏左下角原生发弹幕入口；保留弹幕播放与弹幕开关"
        Item.COLLECT_COUNT, Item.COMMENT_COUNT, Item.LIKE_COUNT -> "仅隐藏独立原生数字控件；Compose 合并渲染时不强拆"
        Item.TITLE, Item.DESCRIPTION, Item.EPISODE -> "原生信息区匹配文字或模型；合集当前集数与介绍合并时支持安全拆分"
        Item.TOP_MASK, Item.BOTTOM_MASK, Item.PAUSE_ICON, Item.RED_DOT -> "仅识别明确的原生标识；当前客户端效果待验证"
        Item.COLLECT, Item.COMMENT, Item.LIKE -> "隐藏对应交互入口；不改变收藏、评论或点赞状态"
        else -> "原生控件或明确语义匹配；未识别时保留"
    }
}
