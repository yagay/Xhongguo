package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema

class SettingsConsolidationTest {
    @Test fun rightControlsUseOnlyFiveWholeGroupSwitchesPerPage() {
        val expected=setOf(PlayerControlPolicy.Item.AUTHOR_CARD,PlayerControlPolicy.Item.COLLECT,
            PlayerControlPolicy.Item.COMMENT,PlayerControlPolicy.Item.LIKE,PlayerControlPolicy.Item.SHARE)
        assertEquals(expected,PlayerControlPolicy.rightItems)
        assertEquals(10,PlayerControlPolicy.rightKeys.size)
        for(scope in PlayerControlPolicy.Scope.entries) {
            val oldKeys=listOf("collect_count","comment_count","like_count","share_label","author_avatar","author_follow")
                .map { "player_control_"+scope.prefix+"_"+it }.toSet()
            assertTrue(oldKeys.intersect(PlayerControlPolicy.keys).isEmpty())
            assertTrue(SettingsSchema.items.none { it.key in oldKeys })
            assertTrue(PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it in oldKeys }.isEmpty())
            val other=PlayerControlPolicy.Scope.entries.first { it!=scope }
            for(item in expected) {
                val option=PlayerControlPolicy.Option(scope,item)
                val row=SettingsSchema.visibleItems.single { it.key==option.key }
                assertEquals(SettingsSchema.Kind.SWITCH,row.kind)
                assertEquals(setOf(option),PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==option.key })
                assertEquals(mapOf(option.key to true),SettingsConsolidation.booleanValues(option.key,true))
                assertEquals(mapOf(option.key to false),SettingsConsolidation.booleanValues(option.key,false))
                val copied=SettingsConsolidation.copyScope(scope) { it==option.key || it in oldKeys }
                assertEquals(true,copied[PlayerControlPolicy.Option(other,item).key])
                assertTrue(copied.keys.all { it in PlayerControlPolicy.keys })
                assertTrue(SettingsConsolidation.preset("reset",scope).keys.none { it in oldKeys })
            }
        }
    }
    @Test fun gestureLegacyKeysAreAcceptedButNotVisible() {
        assertTrue(SettingsSchema.items.none { it.key in VideoGesturePolicy.legacyKeys })
        assertTrue(VideoGesturePolicy.legacyKeys.all { SettingsRegistry.validValue(it,true) })
        assertEquals(VideoGesturePolicy.PORTRAIT,SettingsConsolidation.primary(VideoGesturePolicy.REVEAL))
        val rows=SettingsSchema.visibleItems.filter { it.key in VideoGesturePolicy.keys }
        assertEquals(VideoGesturePolicy.keys.associateWith { VideoGesturePolicy.OFFICIAL },SettingsSchema.resetValues(rows))
    }
    @Test fun mallAliasRemainsCompatibleUntilExplicitEdit() {
        assertTrue(SettingsConsolidation.mallDisabled { it==PlayerControlPolicy.MASTER || it==SettingsConsolidation.mallAlias })
        assertFalse(SettingsConsolidation.mallDisabled { it==SettingsConsolidation.mallAlias })
        assertEquals(mapOf(SettingsConsolidation.MALL to false,SettingsConsolidation.mallAlias to false),SettingsConsolidation.booleanValues(SettingsConsolidation.MALL,false))
    }
    @Test fun navigationAndPlayerPresetsAreIndependent() {
        val nav=PlayerControlPolicy.options.first { it.key in PlayerControlPolicy.navigationKeys }
        val player=PlayerControlPolicy.options.first { it.key !in PlayerControlPolicy.navigationKeys }
        assertEquals(setOf(nav),PlayerControlPolicy.selected(true) { it==nav.key || it==player.key })
        assertEquals(setOf(player),PlayerControlPolicy.selected(false) { it==PlayerControlPolicy.MASTER || it==nav.key || it==player.key })
        assertTrue(PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==nav.key }.contains(nav))
        for(name in listOf("clear","playback","reset","progress")) {
            val changes=SettingsConsolidation.preset(name,PlayerControlPolicy.Scope.HOME)
            assertTrue(changes.keys.intersect(PlayerControlPolicy.navigationKeys).isEmpty())
            assertFalse(PlayerControlPolicy.NAVIGATION_MASTER in changes)
            assertFalse(SettingsKeys.LEGACY_CLEAR_SCREEN in changes)
            assertFalse(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR in changes)
            if(name!="progress") {
                assertTrue(changes.keys.intersect(SettingsCatalog.progressKeys).isEmpty())
                assertFalse(SettingsKeys.LEGACY_HIDE_PROGRESS in changes)
            }
        }
    }
    @Test fun progressPresetAndSinglePageOverride() {
        val home=SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.HOME)
        val series=SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.SERIES)
        val all=SettingsConsolidation.preset("progress",PlayerControlPolicy.Scope.HOME)
        assertEquals(true,all[home]); assertEquals(true,all[series])
        val edit=SettingsConsolidation.progressValues(home,false,true)
        assertEquals(false,edit[home]);assertEquals(true,edit[series]);assertEquals(false,edit["progress_off"])
    }
}
