package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class AdCleanupPolicyTest {
    @Test fun adsDefaultOnAndContentFiltersRemainOptIn() {
        val selected = AdCleanupPolicy.selected { _, default -> default }
        assertEquals(21, selected.size)
        assertEquals(setOf(AdCleanupPolicy.Category.PUGC, AdCleanupPolicy.Category.TYPES,
            AdCleanupPolicy.Category.TAGS), AdCleanupPolicy.Category.entries.toSet() - selected)
        assertTrue(SettingsRegistry.defaultBoolean(AdCleanupPolicy.MASTER))
        assertEquals(24, AdCleanupPolicy.keys.size)
        for (category in AdCleanupPolicy.Category.entries) {
            assertEquals(category.defaultOn, SettingsCatalog.definition(category.key).defaultEnabled)
            assertEquals(category.defaultOn,category in selected)
            assertEquals(listOf(AdCleanupPolicy.MASTER), SettingsCatalog.definition(category.key).parentKeys)
            assertEquals(SettingsCatalog.Page.ADS, SettingsCatalog.page(category.key))
            assertEquals(AdCleanupPolicy.MASTER, FeatureAvailabilityPolicy.key(category.key))
        }
    }
    @Test fun savedChoicesOverrideAdDefaultsInBothDirections() {
        val saved = AdCleanupPolicy.Category.entries.associate { it.key to !it.defaultOn }
        val prefs = com.yagay.xhongguo.hooks.RuntimeSettingsValues(saved)
        val selected = AdCleanupPolicy.selected { key, fallback -> prefs.getBoolean(key, fallback) }
        for (category in AdCleanupPolicy.Category.entries) {
            assertEquals(!category.defaultOn, category in selected)
            assertEquals(!category.defaultOn, prefs.getBoolean(category.key))
        }
    }
    @Test fun filterPreferencesAndPromotionBoundaries() {
        assertTrue(SettingsTransaction.known("ad_rule_tag_都市"))
        assertTrue(SettingsTransaction.known("ad_rule_type_1004"))
        assertFalse(SettingsTransaction.known("ad_rule_type_invalid"))
        assertFalse(SettingsTransaction.known("ad_rule_tag_"))
        assertTrue(com.yagay.xhongguo.hooks.CommentPromotionContract.isPromotion("活动", null))
        assertFalse(com.yagay.xhongguo.hooks.CommentPromotionContract.isPromotion("榜单","热门评论"))
        assertTrue(com.yagay.xhongguo.hooks.FeedTagPolicy.isBlocked(setOf("都市"),setOf("都市")))
        assertFalse(com.yagay.xhongguo.hooks.FeedTagPolicy.isBlocked(setOf("都市"),setOf("都市爱情")))
    }
    @Test fun masterAndIndividualSwitchesAreIndependent() {
        val selected = AdCleanupPolicy.selected { key, default ->
            if (key == AdCleanupPolicy.Category.PAUSE.key) false else default
        }
        assertFalse(AdCleanupPolicy.enabled(true, true, selected, AdCleanupPolicy.Category.PAUSE))
        assertTrue(AdCleanupPolicy.enabled(true, true, selected, AdCleanupPolicy.Category.FEED))
        assertFalse(AdCleanupPolicy.enabled(true, false, selected, AdCleanupPolicy.Category.FEED))
        assertFalse(AdCleanupPolicy.enabled(false, true, selected, AdCleanupPolicy.Category.FEED))
        assertTrue(AdCleanupPolicy.enabled(true, true, selected, AdCleanupPolicy.Category.FEED))
    }
}
