package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsBulkSelectionTest {
    @Test fun candidateGroupsAreScopedAndExcludeMasters() {
        val items=SettingsSchema.visibleItems
        val home=SettingsGroups.groups(SettingsCatalog.Page.CONTENT,PlayerControlPolicy.Scope.HOME,items)
        assertFalse(home.any { it.title=="首页功能" })
        val nav=SettingsBulkSelection.candidates(SettingsCatalog.Page.CONTENT,home.single { it.title=="底部导航" }.items)
        assertTrue(nav.size>=3)
        assertTrue(nav.all { it.key in PlayerControlPolicy.navigationKeys })
        assertFalse(nav.any { it.key==PlayerControlPolicy.NAVIGATION_MASTER || it.key==SettingsConsolidation.MALL })
        val menu=SettingsGroups.groups(SettingsCatalog.Page.MENUS,PlayerControlPolicy.Scope.HOME,items)
        val danmaku=SettingsBulkSelection.candidates(SettingsCatalog.Page.MENUS,menu.last().items)
        assertEquals(DanmakuMenuPolicy.keys-DanmakuMenuPolicy.DISABLE,danmaku.map { it.key }.toSet())
        assertEquals(danmaku.map { it.key }.toSet(),SettingsGroups.counted(menu.last().items).map { it.key }.toSet())
        assertTrue(SettingsBulkSelection.candidates(SettingsCatalog.Page.DISPLAY,items).isEmpty())
        assertTrue(SettingsBulkSelection.candidates(SettingsCatalog.Page.PLAYER,items).isEmpty())
        for(scope in PlayerControlPolicy.Scope.entries) {
            val groups=SettingsGroups.groups(SettingsCatalog.Page.CONTROLS,scope,items)
            val candidates=groups.flatMap { SettingsBulkSelection.candidates(SettingsCatalog.Page.CONTROLS,it.items) }
            assertTrue(candidates.all { SettingsGroups.scope(it)==scope && it.key !in SettingsCatalog.progressKeys })
        }
    }
    @Test fun allowlistIsGroupedWithoutJoiningLegacyBulkSelection() {
        val items=SettingsSchema.visibleItems
        val menu=SettingsGroups.groups(SettingsCatalog.Page.MENUS,PlayerControlPolicy.Scope.HOME,items)
        assertEquals(2,menu.size)
        assertTrue(items.none { it.page==SettingsCatalog.Page.UNCLASSIFIED || SettingsGroups.groupName(it)=="未分类" })
        val longPress=menu.first()
        val allowed=SurfaceAllowlist.key(VideoMenuPolicy.key("SPEED"))
        val row=longPress.items.single { it.key==allowed }
        assertEquals("独立白名单",SettingsGroups.subsection(longPress,row))
        assertTrue(allowed !in SettingsBulkSelection.candidates(SettingsCatalog.Page.MENUS,longPress.items).map { it.key })
        for(scope in PlayerControlPolicy.Scope.entries) {
            val groups=SettingsGroups.groups(SettingsCatalog.Page.CONTROLS,scope,items)
            val right=groups.single { it.title=="右侧区域" }
            assertTrue(right.items.any { it.key==SurfaceAllowlist.Region.RIGHT.mode })
            val options=right.items.filter { it.key.startsWith(SurfaceAllowlist.PREFIX) }
            assertTrue(options.isNotEmpty() && options.all { SettingsGroups.scope(it)==scope })
        }
    }
    @Test fun triStateAndNoOpHandling() {
        val entries=listOf(SettingsBulkSelection.Selection("off",0),SettingsBulkSelection.Selection("count",1),SettingsBulkSelection.Selection("all",2))
        val all=SettingsBulkSelection.Action.ALL
        val none=SettingsBulkSelection.Action.NONE
        val invert=SettingsBulkSelection.Action.INVERT
        assertEquals(mapOf("off" to 2,"count" to 2),SettingsBulkSelection.plan(all,entries,false))
        assertEquals(mapOf("count" to 0,"all" to 0),SettingsBulkSelection.plan(none,entries,false))
        assertEquals(mapOf("off" to 2,"count" to 0,"all" to 0),SettingsBulkSelection.plan(invert,entries,false))
        assertFalse(SettingsBulkSelection.enabled(all,listOf(entries.last()),false))
        assertFalse(SettingsBulkSelection.enabled(none,listOf(entries.first()),false))
        assertFalse(SettingsBulkSelection.enabled(invert,emptyList(),false))
        assertFalse(SettingsBulkSelection.enabled(invert,entries,true))
        assertTrue(SettingsBulkSelection.plan(invert,entries,true).isEmpty())
    }
}
