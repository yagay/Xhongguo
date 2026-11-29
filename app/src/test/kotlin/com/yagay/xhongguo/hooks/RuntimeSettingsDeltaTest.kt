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
    @Test fun removedKeyCountsAsChange() {
        assertEquals(setOf("x"),RuntimeSettingsDelta.changed(mapOf("x" to false),emptyMap<String,Any>()))
    }
}
