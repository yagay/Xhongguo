package com.yagay.xhongguo

import com.yagay.xhongguo.ui.SettingsSchema
import com.yagay.xhongguo.hooks.RuntimeSettingsDelta
import org.junit.Assert.*
import org.junit.Test

class SettingsFeaturePolicyTest {
    @Test fun conflictUsesEffectiveProgressAndPreservesStoredChoice() {
        val key=SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.HOME)
        assertNull(SettingsFeaturePolicy.conflict("timeline_home") { it==key })
        assertNotNull(SettingsFeaturePolicy.conflict("timeline_home") { it==key || it==PlayerControlPolicy.MASTER })
        assertNull(SettingsFeaturePolicy.conflict("timeline_series") { it==key || it==PlayerControlPolicy.MASTER })
        assertTrue(SettingsFeaturePolicy.conflict("timeline_home") { it==SettingsKeys.LEGACY_HIDE_PROGRESS || it=="restore_controls_pause" }!!.contains("暂停"))
    }
    @Test fun configuredIsNotApplied() {
        fun status(master:Boolean,parents:Boolean,availability:FeatureAvailabilityPolicy.State)=SettingsFeaturePolicy.status(
            "timeline_enabled",true,master,parents,availability,null,false).state
        assertEquals(SettingsFeaturePolicy.State.MASTER_OFF,status(false,true,FeatureAvailabilityPolicy.State.READY))
        assertEquals(SettingsFeaturePolicy.State.PARENT_OFF,status(true,false,FeatureAvailabilityPolicy.State.READY))
        assertEquals(SettingsFeaturePolicy.State.REGISTERED,status(true,true,FeatureAvailabilityPolicy.State.READY))
        assertEquals(SettingsFeaturePolicy.State.UNKNOWN,status(true,true,FeatureAvailabilityPolicy.State.UNKNOWN))
    }
    @Test fun visibleRowsHaveValidTypedResetAndRuntimeRoutes() {
        for(item in SettingsSchema.visibleItems) {
            assertTrue(item.title.isNotBlank())
            assertTrue(item.summary.isNotBlank())
            val values=SettingsSchema.resetValues(listOf(item))
            assertTrue(values.isNotEmpty())
            for((key,value) in values)assertTrue("invalid reset ${item.key}: $key",SettingsRegistry.validValue(key,value,true,true))
            if(item.key.startsWith("timeline_"))assertTrue(RuntimeSettingsDelta.Feature.TIMELINE.affected(item.key))
            assertFalse(FeatureTraceCatalog.contract(item.key).isBlank())
        }
        val reset=SettingsSchema.resetValues(SettingsSchema.items)
        assertEquals(SettingsRegistry.defaultBoolean(SettingsConsolidation.MALL),reset[SettingsConsolidation.MALL])
        assertEquals(false,reset[SettingsConsolidation.mallAlias])
        assertEquals(false,reset[SettingsConsolidation.timerAlias])
    }
}
