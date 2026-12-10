package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class MineDrawerRuntimeSelectionTest {
    private val youth="mine_drawer_item:@id:144|未成年保护"
    private val share="mine_drawer_item:@id:146|分享主页"
    @Test fun savedNativeIdsWorkBeforeCatalogIsPopulated() {
        MineMenuPolicy.remember(emptyList())
        val raw=mapOf(youth to true,share to true,"mine_drawer_item:未成年保护" to true)
        val selected=MineMenuPolicy.drawerSelection(raw.keys) { raw[it]==true }
        assertEquals(setOf("@id:144","@id:146"),selected.selected)
        assertEquals("@id:144",MineMenuPolicy.drawerToken(144,null,selected.configuredIds))
    }
    @Test fun explicitFalseOverridesEnumFallback() {
        val raw=mapOf(youth to false,"mine_hide_creator" to true)
        val selection=MineMenuPolicy.drawerSelection(raw.keys) { raw[it]==true }
        assertEquals("@id:144",MineMenuPolicy.drawerToken(144,"创作者中心",selection.configuredIds))
        assertFalse("@id:144" in selection.selected)
    }
    @Test fun duplicateNativeAliasesFailOpenAndEditsSynchronize() {
        val renamed="mine_drawer_item:@id:144|青少年保护"
        val current=mapOf(youth to true,renamed to false)
        assertFalse("@id:144" in MineMenuPolicy.drawerSelection(current.keys) { current[it]==true }.selected)
        val plan=SettingsTransaction.plan(current,mapOf(youth to true),SettingsTransaction.Mode.UPDATE)!!
        assertEquals(true,plan.writes[renamed])
    }
    @Test fun catalogDeduplicatesLegacyTitleAndSameNativeId() {
        try {
            MineMenuPolicy.remember(listOf(youth,share,"mine_drawer_item:未成年保护","mine_drawer_item:分享主页"))
            assertEquals(1,MineMenuPolicy.drawer.values.count { it=="未成年保护" })
            assertEquals(1,MineMenuPolicy.drawer.values.count { it=="分享主页" })
        } finally { MineMenuPolicy.remember(emptyList()) }
    }
    @Test fun oldSettingMigratesOnlyToUniqueNativeIdentity() {
        val old=mapOf("mine_drawer_item:未成年保护" to true)
        assertEquals(true,MineMenuPolicy.discoveryDrawerValues(listOf(youth),old)[youth])
        val other="mine_drawer_item:@id:147|未成年保护"
        assertEquals(false,MineMenuPolicy.discoveryDrawerValues(listOf(youth,other),old)[youth])
    }
}
