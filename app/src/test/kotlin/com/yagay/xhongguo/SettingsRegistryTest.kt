package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class SettingsRegistryTest {
    @Test fun registryTypesAreDisjointAndDefaultIntsValid() {
        assertTrue(SettingsRegistry.booleanKeys.intersect(SettingsRegistry.intKeys).isEmpty())
        assertTrue(SettingsRegistry.booleanKeys.intersect(SettingsRegistry.floatKeys).isEmpty())
        assertTrue(SettingsRegistry.intKeys.intersect(SettingsRegistry.floatKeys).isEmpty())
        for(key in SettingsRegistry.intKeys)assertTrue(key,SettingsRegistry.validInt(key,SettingsRegistry.defaultInt(key)))
    }
    @Test fun displayModeRoundTripsExistingKeys() {
        for(mode in 0..3) {
            val v=AppPlaybackModePolicy.values(mode)
            assertEquals(mode,AppPlaybackModePolicy.read(v.getValue("in_app_continuous_playback"),
                v.getValue("in_app_audio_bar"),v.getValue("in_app_mini_player")))
        }
    }
}
