package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class SettingsCatalogTest {
    @Test fun audioDefaultsAndDependencies() {
        val resume = SettingsCatalog.definition("audio_external_auto_resume")
        assertTrue(resume.defaultEnabled)
        assertEquals(SettingsCatalog.Page.AUDIO, resume.page)
        assertEquals(listOf("audio_external_pause"), resume.parentKeys)
        assertEquals(listOf("audio_external_pause", "audio_external_auto_resume"),
            SettingsCatalog.definition("audio_external_resume_delay_ms").parentKeys)
    }

    @Test fun persistedPlaybackOptionsUseTheSameCatalogPages() {
        for(key in listOf("max_quality","quality_smooth","quality_balanced","native_swipe_delayed_release"))
            assertEquals(SettingsCatalog.Page.PLAYER,SettingsCatalog.definition(key).page)
        for(key in listOf("in_app_continuous_playback","in_app_audio_bar","in_app_mini_player","app_playback_mode"))
            assertEquals(SettingsCatalog.Page.BACKGROUND,SettingsCatalog.definition(key).page)
    }

    @Test fun backgroundModesAreExclusive() {
        assertEquals("in_app_mini_player", SettingsCatalog.otherMode("in_app_continuous_playback"))
        assertEquals("in_app_continuous_playback", SettingsCatalog.otherMode("in_app_mini_player"))
        assertNull(SettingsCatalog.otherMode("system_media_playback"))
    }
}
