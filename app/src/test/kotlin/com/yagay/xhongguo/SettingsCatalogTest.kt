package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class SettingsCatalogTest {
    @Test fun audioDefaultsAndDependencies() {
        val resume = SettingsCatalog.definition("audio_external_auto_resume")
        assertTrue(resume.defaultEnabled)
        assertEquals(SettingsCatalog.Page.PLAYER, resume.page)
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

    @Test fun semanticNamesKeepPersistedKeys() {
        assertEquals(listOf("double_tap_comment","progress_off","player_bar","control_hide","nav_bar_off","max_quality","quality_smooth","quality_balanced"),
            listOf(SettingsKeys.DISABLE_DOUBLE_TAP,SettingsKeys.LEGACY_HIDE_PROGRESS,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR,SettingsKeys.LEGACY_CLEAR_SCREEN,SettingsKeys.HIDE_SYSTEM_NAVIGATION,SettingsKeys.MAX_QUALITY,SettingsKeys.QUALITY_SMOOTH,SettingsKeys.QUALITY_BALANCED))
    }
    @Test fun presentationPagesHaveOneCanonicalSection() {
        assertEquals(SettingsCatalog.categories,SettingsCatalog.sections.flatMap { it.second })
        assertEquals(6,SettingsCatalog.categories.size)
        assertEquals(SettingsCatalog.categories.size,SettingsCatalog.categories.toSet().size)
        assertEquals(SettingsCatalog.Page.CONTENT,SettingsCatalog.parent(SettingsCatalog.Page.CONTROLS))
        assertEquals(SettingsCatalog.Page.CONTENT,SettingsCatalog.parent(SettingsCatalog.Page.MENUS))
        assertEquals(SettingsCatalog.Page.PLAYER,SettingsCatalog.canonical(SettingsCatalog.Page.AUDIO))
        assertEquals(SettingsCatalog.Page.MODULE,SettingsCatalog.canonical(SettingsCatalog.Page.ADVANCED))
        assertTrue(SettingsCatalog.categories.all { it.title.isNotBlank() && it.icon.isNotBlank() })
    }
    @Test fun unknownConfigurationDoesNotBecomeAToolSetting() {
        assertEquals(SettingsCatalog.Page.UNCLASSIFIED,SettingsCatalog.page("nonexistent_feature"))
        assertEquals(SettingsCatalog.Page.TOOLS,SettingsCatalog.page("official_playback_probe"))
        assertEquals(SettingsCatalog.Page.CONTENT,SettingsCatalog.page("pull_refresh"))
        assertEquals(SettingsCatalog.Page.CONTROLS,SettingsCatalog.page(SettingsKeys.LEGACY_CLEAR_SCREEN))
    }
    @Test fun backgroundModesAreExclusive() {
        assertEquals("in_app_mini_player", SettingsCatalog.otherMode("in_app_continuous_playback"))
        assertEquals("in_app_continuous_playback", SettingsCatalog.otherMode("in_app_mini_player"))
        assertNull(SettingsCatalog.otherMode("system_media_playback"))
    }
}
