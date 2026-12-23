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
    @Test fun eachSurfaceShowsOnlyItsActiveListAndWritesOnlyItsActiveKeys() {
        val both=SettingsSchema.items
        for(region in SurfaceAllowlist.Region.entries) {
            val black=SettingsSchema.visibleItems { false }
            val white=SettingsSchema.visibleItems { it==region.mode }
            val choices=both.filter { it.key.startsWith(SurfaceAllowlist.PREFIX) && SurfaceAllowlist.region(it.key)==region }
            assertTrue(region.name,choices.isNotEmpty())
            assertEquals(1,white.count { it.key==region.mode })
            assertEquals(1,black.count { it.key==region.mode })
            for(choice in choices) {
                val base=SurfaceAllowlist.legacy(choice.key)
                if(black.none { it.key==base })continue
                assertFalse(black.any { it.key==choice.key })
                assertTrue(white.any { it.key==choice.key })
                assertFalse(white.any { it.key==base })
                assertEquals(SettingsGroups.groupName(black.single { it.key==base }),SettingsGroups.groupName(choice))
                assertEquals(choice.key,SettingsSchema.modeKey(base) { it==region.mode })
                assertEquals(base,SettingsSchema.modeKey(choice.key) { false })
            }
            assertTrue(white.filter { it.key.startsWith(SurfaceAllowlist.PREFIX) }.all { SurfaceAllowlist.region(it.key)==region })
            val page=white.single { it.key==region.mode }.page
            val results=SettingsSchema.search("",white)
            assertEquals(white.map { it.key },results.map { it.key })
            for(scope in PlayerControlPolicy.Scope.entries) {
                val active=SettingsGroups.groups(page,scope,white).flatMap { SettingsBulkSelection.candidates(page,it.items) }
                assertTrue(active.none { candidate -> choices.any { SurfaceAllowlist.legacy(it.key)==candidate.key } })
            }
        }
    }
    @Test fun whitelistDoesNotShowInactiveMastersOrProtectedVideoItems() {
        val items=SettingsSchema.visibleItems { it in SurfaceAllowlist.modes }
        assertFalse(items.any { it.key in setOf(VideoMenuPolicy.MASTER,PlayerControlPolicy.NAVIGATION_MASTER,"hide_mine_shortcuts","hide_mine_drawer") })
        assertTrue(items.any { it.key=="disable_shopping_mall" })
        assertTrue(items.any { it.key=="video_longpress_settings" })
        assertTrue(items.any { it.key==PlayerControlPolicy.MASTER })
        assertTrue(items.none { it.key in VideoMenuPolicy.keys })
    }
    @Test fun discoveredCategoryAppearsOnceAndDefaultsToNotAllowed() {
        val key=HomeCategoryPolicy.candidate("future_carousel","新分类")!!
        val previous=HomeCategoryPolicy.discovered.keys.toList()
        try {
            HomeCategoryPolicy.remember(previous+key)
            val allow=SurfaceAllowlist.key(key)
            val visible=SettingsSchema.visibleItems { it==SurfaceAllowlist.Region.TOP.mode }
            assertEquals(listOf(allow),SettingsSchema.search("新分类",visible).map { it.key })
            assertFalse(SettingsRegistry.defaultBoolean(allow))
            assertEquals(listOf(key),SettingsSchema.search("新分类").map { it.key })
        } finally {
            HomeCategoryPolicy.remember(previous)
        }
    }
    @Test fun allSevenFilterGroupsContainOnlyTheirOwnRowsAndBulkTargets() {
        val masters=mapOf(
            SurfaceAllowlist.Region.VIDEO to VideoMenuPolicy.MASTER,
            SurfaceAllowlist.Region.BOTTOM to PlayerControlPolicy.NAVIGATION_MASTER,
            SurfaceAllowlist.Region.SHORTCUTS to "hide_mine_shortcuts",
            SurfaceAllowlist.Region.DRAWER to "hide_mine_drawer"
        )
        for(white in listOf(false,true)) {
            val items=SettingsSchema.visibleItems { white }
            for(region in SurfaceAllowlist.Region.entries) {
                val page=items.single { it.key==region.mode }.page
                for(scope in PlayerControlPolicy.Scope.entries) {
                    if(scope==PlayerControlPolicy.Scope.SERIES && region==SurfaceAllowlist.Region.TOP)continue
                    val group=SettingsGroups.groups(page,scope,items).single { g->g.items.any { it.key==region.mode } }
                    val choices=group.items.filter { it.key!=region.mode && it.key!=masters[region] }
                    assertTrue(region.name,choices.isNotEmpty())
                    val expected=items.filter { item->
                        val key=item.key
                        key!=region.mode && (SurfaceAllowlist.region(key)==region ||
                            SurfaceAllowlist.region(SurfaceAllowlist.key(key))==region ||
                            region==SurfaceAllowlist.Region.VIDEO && key in VideoMenuPolicy.keys) &&
                            SettingsGroups.scope(item).let { it==null || it==scope }
                    }
                    assertEquals(region.name,expected.map { it.key }.toSet(),choices.map { it.key }.toSet())
                    assertTrue(choices.all { it.key.startsWith(SurfaceAllowlist.PREFIX)==white })
                    val counted=SettingsGroups.counted(group.items).map { it.key }.toSet()
                    val bulk=SettingsBulkSelection.candidates(page,group.items).map { it.key }.toSet()
                    assertEquals(region.name,choices.map { it.key }.toSet(),counted)
                    assertEquals(region.name,counted,bulk)
                }
            }
        }
    }
    @Test fun discoveredHomeTabIsIncludedInBlackAndWhiteBulkTargets() {
        val key=HomeCategoryPolicy.candidate("future_carousel_bulk","新发现的分类")!!
        val previous=HomeCategoryPolicy.discovered.keys.toList()
        try {
            HomeCategoryPolicy.remember(previous+key)
            for(white in listOf(false,true)) {
                val items=SettingsSchema.visibleItems { white }
                val page=SettingsCatalog.Page.CONTROLS
                val group=SettingsGroups.groups(page,PlayerControlPolicy.Scope.HOME,items)
                    .single { g->g.items.any { it.key==SurfaceAllowlist.Region.TOP.mode } }
                val row=if(white)SurfaceAllowlist.key(key) else key
                assertTrue(SettingsGroups.counted(group.items).any { it.key==row })
                assertTrue(SettingsBulkSelection.candidates(page,group.items).any { it.key==row })
            }
        } finally {
            HomeCategoryPolicy.remember(previous)
        }
    }
    @Test fun unscopedModeRowsDoNotRepeatAndLegacyShortcutsStayFlat() {
        val items=SettingsSchema.items
        for(page in SettingsCatalog.allPages) {
            val direct=items.filter { it.page==page && SettingsGroups.direct(it) }.map { it.key }
            val scopes=if(page==SettingsCatalog.Page.CONTROLS) PlayerControlPolicy.Scope.entries else listOf(PlayerControlPolicy.Scope.HOME)
            val groups=scopes.flatMap { SettingsGroups.groups(page,it,items) }.distinctBy { it.id }
            val rows=direct+groups.flatMap { it.items }.map { it.key }
            assertTrue(rows.groupingBy { it }.eachCount().all { (key,count)->
                count==1 || page==SettingsCatalog.Page.CONTROLS && key in SettingsGroups.sharedScopeModes && count==scopes.size
            })
            for(scope in scopes) {
                val local=direct+SettingsGroups.groups(page,scope,items).flatMap { it.items }.map { it.key }
                assertEquals(local.size,local.toSet().size)
            }
            assertEquals(items.filter { it.page==page }.map { it.key }.toSet(),rows.toSet())
        }
        val mine=SettingsGroups.groups(SettingsCatalog.Page.CONTENT,PlayerControlPolicy.Scope.HOME,items)
        val shortcuts=mine.single { it.id.endsWith(":shortcuts") }
        assertTrue(shortcuts.items.all { SettingsGroups.subsection(shortcuts,it).isBlank() })
        assertTrue(shortcuts.items.any { it.key==SurfaceAllowlist.Region.SHORTCUTS.mode })
        assertTrue(mine.none { it.id.endsWith(":shortcut_allow") || it.id.endsWith(":drawer_allow") })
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
