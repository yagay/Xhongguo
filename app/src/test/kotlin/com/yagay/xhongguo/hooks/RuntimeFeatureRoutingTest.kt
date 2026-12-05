package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class RuntimeFeatureRoutingTest {
    @Test fun settingAffectsOnlyItsConsumers() {
        assertEquals(setOf(RuntimeSettingsDelta.Feature.PRESENTATION),RuntimeSettingsDelta.configure(setOf("mini_window_ratio"),false))
        assertEquals(setOf(RuntimeSettingsDelta.Feature.CONTROLS,RuntimeSettingsDelta.Feature.TIMELINE),
            RuntimeSettingsDelta.configure(setOf("player_control_home_author_card"),false))
        assertEquals(setOf(RuntimeSettingsDelta.Feature.PRESENTATION,RuntimeSettingsDelta.Feature.AUDIO),
            RuntimeSettingsDelta.configure(setOf("system_media_playback"),false))
    }
    @Test fun fullConfigIncludesEverySubscriber() {
        assertEquals(RuntimeSettingsDelta.Feature.entries.toSet(),RuntimeSettingsDelta.configure(setOf("master_on"),false))
    }
}
