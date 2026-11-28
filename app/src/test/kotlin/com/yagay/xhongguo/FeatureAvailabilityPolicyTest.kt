package com.yagay.xhongguo

import org.junit.Test
import org.junit.Assert.*
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State
import com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence

class FeatureAvailabilityPolicyTest {
    @Test fun allAvailabilityStatesRemainVisible() {
        assertTrue(FeatureAvailabilityPolicy.visible(State.UNKNOWN, true, false))
        assertTrue(FeatureAvailabilityPolicy.visible(State.PARTIAL, true, false))
        assertTrue(FeatureAvailabilityPolicy.visible(State.UNSUPPORTED, true, false))
        assertTrue(FeatureAvailabilityPolicy.visible(State.UNSUPPORTED, true, true))
        assertTrue(FeatureAvailabilityPolicy.visible(State.UNSUPPORTED, false, false))
    }
    @Test fun differentClientsDoNotHideWorkingFeature() {
        val no = Evidence(State.UNSUPPORTED, "no binding")
        val ready = Evidence(State.READY, "registered")
        assertEquals(State.PARTIAL, FeatureAvailabilityPolicy.aggregate(listOf(no, ready)).state)
        assertEquals(State.UNSUPPORTED, FeatureAvailabilityPolicy.aggregate(listOf(no, no)).state)
        assertEquals(State.UNKNOWN, FeatureAvailabilityPolicy.aggregate(emptyList()).state)
    }
    @Test fun visibilityDefaultsAndDependencies() {
        assertFalse(SettingsCatalog.definition("auto_hide_unsupported").defaultEnabled)
        assertTrue(SettingsCatalog.definition("show_unsupported").defaultEnabled)
        assertTrue(SettingsCatalog.definition("show_experimental").defaultEnabled)
        assertEquals("default_speed", FeatureAvailabilityPolicy.key("default_speed_value"))
        assertEquals("audio_external_pause", FeatureAvailabilityPolicy.key("audio_external_resume_delay_ms"))
        assertFalse("vip_icon" in FeatureAvailabilityPolicy.retired)
        assertFalse("vip_unlock" in FeatureAvailabilityPolicy.retired)
        assertFalse(SettingsCatalog.definition("vip_unlock").defaultEnabled)
        assertFalse(SettingsCatalog.definition("vip_icon").defaultEnabled)
    }
}
