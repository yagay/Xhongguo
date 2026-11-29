package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.VideoMenuPolicy

/** Presentation only: keys, defaults and host behaviors remain in SettingsSchema/Catalog. */
internal object SettingsGroups {
    data class Group(val id: String, val title: String, val items: List<SettingsSchema.Item>)
    val sections=listOf("播放体验" to listOf(SettingsCatalog.Page.BACKGROUND,SettingsCatalog.Page.AUDIO,SettingsCatalog.Page.PLAYER),
        "界面与内容" to listOf(SettingsCatalog.Page.DISPLAY,SettingsCatalog.Page.CONTROLS,SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.ADS),
        "模块管理" to listOf(SettingsCatalog.Page.MODULE,SettingsCatalog.Page.ADVANCED,SettingsCatalog.Page.TOOLS))
    val scopes = PlayerControlPolicy.Scope.entries
    fun scope(item: SettingsSchema.Item): PlayerControlPolicy.Scope? =
        PlayerControlPolicy.options.firstOrNull { it.key == item.key }?.scope
    fun direct(item: SettingsSchema.Item): Boolean =
        item.key in setOf(PlayerControlPolicy.MASTER, AdCleanupPolicy.MASTER, "restore_controls_pause")
    fun groupName(item: SettingsSchema.Item): String = when {
        scope(item) != null -> item.group.substringAfter(" · ")
        item.key == AdCleanupPolicy.Category.LIVE.key -> "直播清理"
        item.key in setOf(AdCleanupPolicy.Category.FEED.key, AdCleanupPolicy.Category.STORY.key,
            AdCleanupPolicy.Category.PAUSE.key, AdCleanupPolicy.Category.END.key, AdCleanupPolicy.Category.MOTION.key) -> "视频广告"
        item.key in setOf(AdCleanupPolicy.Category.ICON.key, AdCleanupPolicy.Category.COIN.key,
            AdCleanupPolicy.Category.PENDANT.key, AdCleanupPolicy.Category.RED_PACKET.key) -> "推广挂件"
        item.key == AdCleanupPolicy.Category.MINE.key || item.key in AdCleanupPolicy.minePromotionKeys -> "我的页面广告"
        else -> item.group
    }
    fun groups(page: SettingsCatalog.Page, scope: PlayerControlPolicy.Scope, items: List<SettingsSchema.Item>): List<Group> =
        items.filter { it.page == page && !direct(it) && (scope(it) == null || scope(it) == scope) }
            .groupBy(::groupName).map { (name, values) -> Group(page.name + ":" + (if (page == SettingsCatalog.Page.CONTROLS && values.any { scope(it) != null }) scope.prefix + ":" else "") + name, name, values) }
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
