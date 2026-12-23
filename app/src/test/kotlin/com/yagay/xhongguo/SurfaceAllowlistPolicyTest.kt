package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.HomeTopTabPolicy
import org.junit.Assert.*
import org.junit.Test

class SurfaceAllowlistPolicyTest {
    @Test fun ordinaryAndAllowSelectionsAreIndependent() {
        val base="player_control_home_like"
        val allow=SurfaceAllowlist.key(base)
        assertEquals(SurfaceAllowlist.Region.RIGHT,SurfaceAllowlist.region(allow))
        assertNotEquals(base,allow)
        assertEquals(SettingsRegistry.ValueType.BOOLEAN,SettingsRegistry.typeOf(allow,true))
        assertFalse(SettingsRegistry.defaultBoolean(allow))
        assertNull(SurfaceAllowlist.region(SurfaceAllowlist.key("player_control_series_back")))
        assertNull(SurfaceAllowlist.region(SurfaceAllowlist.key("player_control_home_progress")))
        assertNull(SurfaceAllowlist.region(SurfaceAllowlist.key("disable_shopping_mall")))
        assertNull(SurfaceAllowlist.region(SurfaceAllowlist.key("unknown_key")))
    }
    @Test fun onlyVerifiedOptionalEntriesMayDefaultToHidden() {
        assertTrue(SurfaceAllowlist.hide(null,emptySet(),allowlist=true))
        assertFalse(SurfaceAllowlist.hide(null,emptySet(),allowlist=true,protected=true))
        assertFalse(SurfaceAllowlist.hide("keep",setOf("keep"),allowlist=true))
        assertTrue(SurfaceAllowlist.hide("old",setOf("old"),allowlist=false))
        assertFalse(SurfaceAllowlist.hide("new",setOf("old"),allowlist=false))
    }
    @Test fun modeChangesReachTheCorrectRuntimeSubscriber() {
        val delta=com.yagay.xhongguo.hooks.RuntimeSettingsDelta
        val features=com.yagay.xhongguo.hooks.RuntimeSettingsDelta.Feature.entries
        for(region in SurfaceAllowlist.Region.entries) {
            val expected=when(region) {
                SurfaceAllowlist.Region.VIDEO -> "VIDEO_MENU"
                SurfaceAllowlist.Region.SHORTCUTS,SurfaceAllowlist.Region.DRAWER -> "MINE"
                else -> "CONTROLS"
            }
            assertEquals(listOf(expected),features.filter { it.affected(region.mode) }.map { it.name })
            assertEquals(setOf(expected),delta.configure(setOf(region.mode),false).map { it.name }.toSet())
        }
        assertEquals(setOf("MINE"),delta.configure(setOf(SurfaceAllowlist.key("mine_hide_orders")),false).map { it.name }.toSet())
        assertEquals(setOf("VIDEO_MENU"),delta.configure(setOf(SurfaceAllowlist.key(VideoMenuPolicy.key("SPEED"))),false).map { it.name }.toSet())
    }
    @Test fun togglingModeDoesNotOverwriteSelectionsAndAliasesStayIndependent() {
        val old="mine_drawer_item:@id:11|原名"
        val new="mine_drawer_item:@id:11|新名"
        val before=mapOf(old to true,SurfaceAllowlist.key(old) to true)
        val next=SettingsTransaction.plan(before,mapOf(SurfaceAllowlist.key(new) to false),
            SettingsTransaction.Mode.UPDATE)!!
        assertEquals(false,next.writes[SurfaceAllowlist.key(old)])
        assertFalse(old in next.writes)
        assertTrue(next.removals.isEmpty())
    }
    @Test fun pagerKeepsSelectedCategoryAndAlwaysKeepsOne() {
        val original=listOf(HomeTopTabPolicy.Tab(1,"推荐","Recommend"),HomeTopTabPolicy.Tab(2,"新项目",null))
        val allHidden=HomeTopTabPolicy.plan(original,1,emptySet(),true)!!
        assertEquals(listOf(1),allHidden.kept)
        assertTrue(allHidden.retainedLast)
        assertEquals(2,allHidden.selectedId)
    }
}
