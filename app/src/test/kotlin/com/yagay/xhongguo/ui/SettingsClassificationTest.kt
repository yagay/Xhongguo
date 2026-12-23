package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsClassificationTest {
    @Test fun canonicalLocationsAndIndependentBehavior() {
        val items=SettingsSchema.visibleItems
        fun item(key:String)=items.single { it.key==key }
        assertEquals("导航附加功能",SettingsGroups.groupName(item(SettingsConsolidation.MALL)))
        assertTrue(item(SettingsConsolidation.MALL).parents.isEmpty())
        assertTrue(SettingsGroups.independentNavigation(item(SettingsConsolidation.MALL)))
        assertEquals(SettingsCatalog.Page.PLAYER,item("pull_refresh").page)
        assertEquals("手势操作",SettingsGroups.groupName(item("pull_refresh")))
        assertEquals("显示与亮度",SettingsGroups.groupName(item("oled_protect")))
        assertEquals("模块入口",SettingsGroups.groupName(item("notification_menu")))
        assertEquals("模块入口",SettingsGroups.groupName(item("video_longpress_settings")))
        assertEquals("红果功能",SettingsGroups.groupName(item("download_limit_unlimit")))
        assertEquals("红果功能",SettingsGroups.groupName(item("vip_unlock")))
        val live=item(AdCleanupPolicy.Category.LIVE.key)
        assertTrue(SettingsGroups.trailingDirect(live))
        assertEquals(listOf(AdCleanupPolicy.MASTER),live.parents)
        assertEquals("内容过滤",live.aliases.substringBefore(" "))
    }
    @Test fun theFourScreenshotRowsStaySeparateInWhitelistMode() {
        val scope=PlayerControlPolicy.Scope.HOME
        val items=SettingsSchema.visibleItems { true }
        val groups=SettingsGroups.groups(SettingsCatalog.Page.CONTROLS,scope,items)
        val top=groups.single { it.title=="顶部工具" }
        val expected=listOf(PlayerControlPolicy.Item.MENU,PlayerControlPolicy.Item.SEARCH,
            PlayerControlPolicy.Item.SPEED_ENTRY,PlayerControlPolicy.Item.TOP_MASK)
            .map { PlayerControlPolicy.Option(scope,it).key }.toSet()
        assertEquals(expected,top.items.map { it.key }.toSet())
        assertTrue(top.items.all { it.title.startsWith("隐藏") })
        val categories=groups.single { it.title=="首页顶部分类" }
        assertTrue(categories.items.filterNot { it.key==SurfaceAllowlist.Region.TOP.mode }
            .all { it.title.startsWith("允许显示：") })
    }
    @Test fun controlLocationsAreConsistentInBothScopes() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            fun group(control:PlayerControlPolicy.Item):String=SettingsGroups.groupName(SettingsSchema.visibleItems.single { it.key==PlayerControlPolicy.Option(scope,control).key })
            assertEquals("顶部工具",group(PlayerControlPolicy.Item.TOP_MASK))
            assertEquals("底部区域",group(PlayerControlPolicy.Item.BOTTOM_MASK))
            assertEquals("暂停图标",group(PlayerControlPolicy.Item.PAUSE_ICON))
            assertEquals("视频标签与推广控件",group(PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS))
        }
        assertTrue(SettingsSchema.search("底部导航 商城").any { it.key==SettingsConsolidation.MALL })
        assertTrue(SettingsSchema.search("手势操作 下拉刷新").any { it.key=="pull_refresh" })
    }
}
