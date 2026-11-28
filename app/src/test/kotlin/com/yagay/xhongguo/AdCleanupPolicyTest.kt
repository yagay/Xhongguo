package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class AdCleanupPolicyTest {
    @Test fun upgradePreservesExistingDefaults() {
        val selected = AdCleanupPolicy.selected { _, default -> default }
        assertEquals(10, selected.size)
        assertEquals(10, AdCleanupPolicy.keys.size)
        for (category in AdCleanupPolicy.Category.entries) {
            assertTrue(SettingsCatalog.definition(category.key).defaultEnabled)
            assertEquals(listOf(AdCleanupPolicy.MASTER), SettingsCatalog.definition(category.key).parentKeys)
            assertEquals(SettingsCatalog.Page.CONTENT, SettingsCatalog.page(category.key))
            assertEquals(AdCleanupPolicy.MASTER, FeatureAvailabilityPolicy.key(category.key))
        }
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
