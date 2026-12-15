package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsRowPolicyTest {
    @Test fun optionalInfoKeepsBooleanControlAtTrailingEdge() {
        // Expanded/compact rows have the same weighted labels. A stacked row
        // uses a separate trailing control strip without labels.
        for(base in listOf(listOf("labels","value","switch"),listOf("value","switch"))) {
            val withInfo=base.toMutableList()
            withInfo.add(CommonSettingsRow.infoInsertionIndex(base.indexOf("switch"),base.size),"info")
            assertEquals("switch",withInfo.last())
            assertEquals("info",withInfo[withInfo.lastIndex-1])
        }
        // Value-only rows preserve the existing info-button position.
        assertEquals(2,CommonSettingsRow.infoInsertionIndex(null,2))
        assertEquals(2,CommonSettingsRow.infoInsertionIndex(-1,2))
    }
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
