package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema

class SettingsSchemaTest {
    @Test fun allOriginalVisibleSettingsHaveAUniqueDefinition() {
        val items = SettingsSchema.items
        assertEquals(items.size, items.map { it.key }.distinct().size)
        val defaults = items.flatMap { SettingsSchema.defaults(it).keys }.toSet()
        assertTrue(defaults.containsAll(listOf("master_on", "system_media_playback", "in_app_mini_player",
            "in_app_continuous_playback", "audio_external_pause", "audio_external_auto_resume",
            "audio_external_resume_delay_ms", "default_speed_value", "ui_theme", "ui_density", "ui_color",
            "download_limit_one_day_episode", "download_limit_one_day_series", "download_limit_total_series")))
    }
    @Test fun playerControlsHaveUniqueKeysAndIndependentDefaults() {
        val options = PlayerControlPolicy.options
        assertEquals(options.size, PlayerControlPolicy.keys.size)
        assertEquals(32, options.count { it.scope == PlayerControlPolicy.Scope.HOME })
        val speed = options.filter { it.item == PlayerControlPolicy.Item.SPEED_ENTRY }
        assertEquals(PlayerControlPolicy.Scope.entries.toSet(), speed.map { it.scope }.toSet())
        assertTrue(speed.all { !SettingsCatalog.definition(it.key).defaultEnabled })
        val keys = SettingsSchema.items.filter { it.page == SettingsCatalog.Page.CONTROLS }.map { it.key }
        assertTrue(keys.containsAll(PlayerControlPolicy.keys))
        assertTrue(keys.containsAll(listOf("control_hide","player_bar","progress_off","restore_controls_pause")))
        assertEquals(keys.size, keys.distinct().size)
        for (key in PlayerControlPolicy.keys) {
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            assertEquals(listOf(PlayerControlPolicy.MASTER), SettingsCatalog.definition(key).parentKeys)
        }
        val only = options.first()
        assertEquals(setOf(only), PlayerControlPolicy.selected { it == PlayerControlPolicy.MASTER || it == only.key })
        assertTrue(PlayerControlPolicy.selected { it == only.key }.isEmpty())
    }
    @Test fun mainLegacyAccountOptionsAreVisibleAndOptIn() {
        for (key in listOf("vip_unlock", "vip_icon")) {
            assertEquals(1, SettingsSchema.items.count { it.key == key })
            assertEquals(SettingsCatalog.Page.CONTENT, SettingsCatalog.page(key))
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
        }
    }
    @Test fun legacyVisibilitySwitchesNoLongerAppear() {
        val keys = SettingsSchema.items.map { it.key }.toSet()
        assertTrue(keys.containsAll(listOf("oled_protect", "app_playback_mode", "double_tap_comment")))
        assertTrue(keys.intersect(setOf("auto_hide_unsupported", "show_unsupported", "show_experimental")).isEmpty())
        for (state in FeatureAvailabilityPolicy.State.entries)
            for (autoHide in listOf(false, true))
                for (showUnsupported in listOf(false, true))
                    assertTrue(FeatureAvailabilityPolicy.visible(state, autoHide, showUnsupported))
    }
    @Test fun advertisingSettingsHaveOneDedicatedPage() {
        val ads = SettingsSchema.items.filter { it.page == SettingsCatalog.Page.ADS }
        assertEquals(AdCleanupPolicy.keys + AdCleanupPolicy.minePromotionKeys + AdCleanupPolicy.MASTER,
            ads.map { it.key }.toSet())
        assertEquals(ads.size, ads.map { it.key }.distinct().size)
        assertTrue(ads.all { it.group == "广告清理" })
        assertTrue(ads.filter { it.key != AdCleanupPolicy.MASTER }.all { it.parents == listOf(AdCleanupPolicy.MASTER) })
        assertTrue(SettingsSchema.items.none { it.key == "ad_block" })
        assertFalse(SettingsCatalog.definition("mine_hide_gold").defaultEnabled)
        assertFalse(SettingsCatalog.definition("mine_hide_banner").defaultEnabled)
    }
    @Test fun modeResetIsAtomicAndDoesNotChangeSystemMedia() {
        val item = SettingsSchema.items.single { it.key == "app_playback_mode" }
        assertEquals(mapOf("in_app_continuous_playback" to false, "in_app_mini_player" to false), SettingsSchema.defaults(item))
        assertEquals(SettingsCatalog.Page.BACKGROUND, item.page)
    }
    @Test fun searchUsesMultipleTermsAndAliases() {
        assertTrue(SettingsSchema.search("小窗 保活").any { it.key == "app_playback_mode" })
        assertTrue(SettingsSchema.search("音频 恢复").any { it.key == "audio_external_auto_resume" })
        assertTrue(SettingsSchema.search("不存在的功能123").isEmpty())
    }
}
