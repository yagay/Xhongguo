package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class TimelinePreferencesTest {
    @Test fun defaultsAndRanges() {
        val a=TimelinePreferences.read { _,default->default }
        assertEquals(11,a.font);assertEquals(90,a.opacity);assertEquals(0,a.background)
        assertEquals(2,a.thickness);assertEquals(6,a.thumb);assertEquals(24,a.height)
        assertEquals(14,a.margin);assertEquals(8,a.gap);assertEquals(4,a.touch)
        assertEquals(0,a.timing);assertEquals(12,TimelinePreferences.keys.size)
        TimelinePreferences.specs.forEach {
            assertTrue(ModuleSettingsStore.validInt(it.key,it.default))
            assertFalse(ModuleSettingsStore.validInt(it.key,it.values.last+1))
            assertTrue(it.key in ModuleSettingsStore.INTS)
            assertEquals(SettingsCatalog.Page.PLAYER,SettingsCatalog.page(it.key))
        }
    }
    @Test fun unsafeValuesClamp() {
        val a=TimelinePreferences.read { _,_->999 }
        assertEquals(36,a.height);assertEquals(18,a.font);assertEquals(12,a.touch)
    }
}
