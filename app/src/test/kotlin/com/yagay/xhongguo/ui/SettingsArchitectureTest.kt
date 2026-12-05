package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsArchitectureTest {
    @Test fun onlyOldAndNewExpansionSlotsChange() {
        assertEquals(setOf("a","b"),SettingsModel.expansionChanges(setOf("a"),"b"))
        assertEquals(setOf("a"),SettingsModel.expansionChanges(setOf("a"),null))
        assertTrue(SettingsModel.expansionChanges(setOf("a"),"a").isEmpty())
        assertEquals(setOf("b"),SettingsModel.expansionChanges(emptySet(),"b"))
    }
    @Test fun independentMallAndProgressRemainVisible() {
        val items=SettingsSchema.visibleItems
        fun item(key:String)=items.single { it.key==key }
        assertFalse(SettingsModel.hideInGroup(item(SettingsConsolidation.MALL)))
        assertTrue(SettingsCatalog.progressKeys.all { !SettingsModel.hideInGroup(item(it)) })
        assertTrue(SettingsModel.hideInGroup(item("mine_hide_orders")))
        assertFalse(SettingsModel.hideInGroup(item("hide_mine_shortcuts")))
        assertTrue(SettingsModel.page(SettingsCatalog.Page.DISPLAY,PlayerControlPolicy.Scope.HOME).items.any { it.key=="timeline_font" })
    }
}
