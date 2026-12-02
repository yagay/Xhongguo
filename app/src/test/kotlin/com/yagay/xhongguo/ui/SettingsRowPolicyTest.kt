package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsRowPolicyTest {
    @Test fun rolesAndDependenciesAreExplicit() {
        val items=SettingsSchema.visibleItems
        fun item(key:String)=items.single { it.key==key }
        fun role(key:String)=SettingsRowPolicy.role(item(key),items)
        assertEquals(SettingsRowPolicy.Role.MASTER,role("timeline_enabled"))
        assertEquals(SettingsRowPolicy.Role.CLEANUP,role("mine_hide_orders"))
        assertEquals(SettingsRowPolicy.Role.VALUE,role("timeline_font"))
        assertEquals(SettingsRowPolicy.Role.COMPLEX,role("disable_shopping_mall"))
        assertTrue(SettingsRowPolicy.hideWhenParentOff(item("audio_external_resume_delay_ms")))
        assertTrue(SettingsRowPolicy.hideWhenParentOff(item("timeline_home")))
        assertFalse(SettingsRowPolicy.hideWhenParentOff(item("mine_hide_orders")))
        assertFalse(SettingsRowPolicy.showInfo(SettingsRowPolicy.Role.CLEANUP))
        assertFalse(SettingsRowPolicy.showSummary(SettingsRowPolicy.Role.VALUE))
        assertTrue(SettingsRowPolicy.showInfo(SettingsRowPolicy.Role.COMPLEX))
    }
}
