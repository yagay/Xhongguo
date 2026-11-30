package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class RuntimeSettingsDeltaTest {
    @Test fun unrelatedThemeAndAudioDoNotResetPlaybackUi() {
        assertTrue(RuntimeSettingsDelta.groups(setOf("ui_color","audio_external_resume_delay_ms")).isEmpty())
        assertEquals(setOf(RuntimeSettingsDelta.Group.QUALITY),RuntimeSettingsDelta.groups(setOf("max_quality")))
    }
    @Test fun masterAndUnknownCompatibilitySettingsReconcileAll() {
        assertEquals(RuntimeSettingsDelta.Group.entries.toSet(),RuntimeSettingsDelta.groups(setOf("master_on")))
        assertEquals(RuntimeSettingsDelta.Group.entries.toSet(),RuntimeSettingsDelta.groups(setOf("legacy_unknown")))
    }
    @Test fun qualitySubscriptionsAndReconciliationAgree() {
        for(key in listOf("max_quality","quality_smooth","quality_balanced","native_swipe_delayed_release")) {
            val features=RuntimeSettingsDelta.configure(setOf(key),false)
            assertTrue(RuntimeSettingsDelta.Feature.QUALITY in features || RuntimeSettingsDelta.Feature.SWIPE in features)
            assertEquals(setOf(RuntimeSettingsDelta.Group.QUALITY),RuntimeSettingsDelta.groups(setOf(key)))
        }
    }
    @Test fun unknownCompatibilityKeyReconfiguresEverySubscriber() {
        assertEquals(RuntimeSettingsDelta.Feature.entries.toSet(),
            RuntimeSettingsDelta.configure(setOf("legacy_unknown"),false))
    }
    @Test fun removedKeyCountsAsChange() {
        assertEquals(setOf("x"),RuntimeSettingsDelta.changed(mapOf("x" to false),emptyMap<String,Any>()))
    }
}
