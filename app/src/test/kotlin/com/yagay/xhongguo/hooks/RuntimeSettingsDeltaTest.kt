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
    @Test fun dynamicMineKeysUseTheirRegisteredTypeBeforeLiveDiscovery() {
        val drawer=com.yagay.xhongguo.MineMenuPolicy.dynamicKey("收藏剧集")
        val shortcut=com.yagay.xhongguo.MineMenuPolicy.shortcutKey("收藏内容")
        for(key in listOf(drawer,shortcut)) {
            assertEquals(setOf(RuntimeSettingsDelta.Feature.MINE),RuntimeSettingsDelta.configure(setOf(key),false))
            assertEquals(setOf(RuntimeSettingsDelta.Group.CLEANUP),RuntimeSettingsDelta.groups(setOf(key)))
        }
    }
    @Test fun pageNavigationUsesTheExistingCleanupReconciliation() {
        val key=com.yagay.xhongguo.PlayerControlPolicy.NAVIGATION_MASTER
        assertEquals(setOf(RuntimeSettingsDelta.Feature.CONTROLS),RuntimeSettingsDelta.configure(setOf(key),false))
        assertEquals(setOf(RuntimeSettingsDelta.Group.CLEANUP),RuntimeSettingsDelta.groups(setOf(key)))
        val m=com.yagay.xhongguo.PlayerControlPolicy.MASTER
        assertTrue(RuntimeSettingsValues(mapOf(m to true)).navigationEnabled())
        assertFalse(RuntimeSettingsValues(mapOf(m to true,key to false)).navigationEnabled())
        assertTrue(RuntimeSettingsValues(mapOf(m to false,key to true)).navigationEnabled())
    }
    @Test fun removedKeyCountsAsChange() {
        assertEquals(setOf("x"),RuntimeSettingsDelta.changed(mapOf("x" to false),emptyMap<String,Any>()))
    }
}
