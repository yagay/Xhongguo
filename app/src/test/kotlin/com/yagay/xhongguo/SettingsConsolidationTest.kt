package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema

class SettingsConsolidationTest {
    @Test fun compositeVisibilityKeepsLegacyKeys() {
        val visible=SettingsSchema.visibleItems
        assertEquals(0,visible.count { it.kind==SettingsSchema.Kind.ACTION_VISIBILITY })
        assertEquals(8,visible.count { it.key in PlayerControlPolicy.actionAliases && it.kind==SettingsSchema.Kind.SWITCH })
        assertTrue(visible.none { it.key in SettingsConsolidation.aliases })
        assertTrue(SettingsSchema.items.map { it.key }.containsAll(SettingsConsolidation.aliases))
        for((button,count) in SettingsConsolidation.pairs) {
            assertEquals(2,SettingsConsolidation.mode(true,true))
            assertEquals(2,SettingsConsolidation.mode(false,true))
            assertEquals(mapOf(button to true,count to false),SettingsConsolidation.booleanValues(button,true))
            assertEquals(mapOf(button to false,count to false),SettingsConsolidation.booleanValues(button,false))
            val option=PlayerControlPolicy.options.single { it.key==button }
            assertEquals(setOf(option),PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==count })
            assertEquals(setOf(option),PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==button || it==count })
            assertEquals(mapOf(button to false,count to false),SettingsSchema.defaults(visible.single { it.key==button }))
            assertFalse(visible.any { it.key==count })
        }
    }
    @Test fun shareIconAndTextUseOneSwitchOnBothPages() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            val share=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.SHARE)
            val legacy=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.SHARE_LABEL)
            assertEquals(share.key,SettingsConsolidation.primary(legacy.key))
            assertEquals(legacy.key,PlayerControlPolicy.actionAliases[share.key])
            assertTrue(SettingsSchema.visibleItems.none { it.key==legacy.key })
            assertEquals(1,SettingsSchema.visibleItems.count { it.key==share.key })
            assertTrue(SettingsSchema.visibleItems.single { it.key==share.key }.summary.contains("图标和文字"))
            assertEquals(setOf(share),PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==legacy.key })
            assertEquals(mapOf(share.key to false,legacy.key to false),SettingsConsolidation.booleanValues(share.key,false))
            val target=PlayerControlPolicy.Scope.entries.first { it!=scope }
            val copied=SettingsConsolidation.copyScope(scope) { it==legacy.key }
            assertEquals(true,copied[PlayerControlPolicy.Option(target,PlayerControlPolicy.Item.SHARE).key])
            assertEquals(false,copied[PlayerControlPolicy.Option(target,PlayerControlPolicy.Item.SHARE_LABEL).key])
        }
    }
    @Test fun gestureAliasIsDeclaredButOnlyCompositeRowIsVisible() {
        val key=VideoGesturePolicy.REVEAL
        val alias=SettingsSchema.items.single { it.key==key }
        assertTrue(SettingsSchema.visibleItems.none { it.key==key })
        assertEquals(SettingsKeys.DISABLE_DOUBLE_TAP,SettingsConsolidation.primary(key))
        assertEquals(VideoGesturePolicy.values(VideoGesturePolicy.OFFICIAL),SettingsSchema.resetValues(listOf(alias)))
        assertTrue(SettingsRegistry.validValue(key,true))
    }
    @Test fun authorAvatarAndFollowAreOneReversibleOption() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            val card=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.AUTHOR_CARD)
            val old=PlayerControlPolicy.authorGroups.getValue(card.key)
            assertEquals(1,SettingsSchema.visibleItems.count { it.key==card.key })
            assertTrue(SettingsSchema.visibleItems.none { it.key in old })
            for(alias in old) {
                assertEquals(card.key,SettingsConsolidation.primary(alias))
                assertEquals(setOf(card),PlayerControlPolicy.selected { it==PlayerControlPolicy.MASTER || it==alias })
            }
            assertEquals(mapOf(card.key to false)+old.associateWith { false },SettingsConsolidation.booleanValues(card.key,false))
        }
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
