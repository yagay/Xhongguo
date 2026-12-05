package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema
class PanelPreferencesTest {
    @Test fun optionsOnlyVisibleInStandaloneWhenEntryEnabled() {
        for(key in PanelPreferences.keys) {
            assertTrue(PanelPreferences.visible(key,true,true))
            assertFalse(PanelPreferences.visible(key,true,false))
            assertFalse(PanelPreferences.visible(key,false,true))
            assertEquals(SettingsCatalog.Page.MODULE,SettingsCatalog.page(key))
            assertEquals(listOf(PanelPreferences.ENTRY),SettingsCatalog.definition(key).parentKeys)
            assertTrue(key in SettingsRegistry.allKeys)
            assertTrue(SettingsSchema.items.any { it.key==key })
        }
    }
    @Test fun heightAndDimRanges() {
        assertEquals(90,SettingsRegistry.defaultInt(PanelPreferences.HEIGHT))
        assertTrue(SettingsRegistry.validInt(PanelPreferences.HEIGHT,30))
        assertFalse(SettingsRegistry.validInt(PanelPreferences.HEIGHT,29))
        assertTrue(SettingsRegistry.validInt(PanelPreferences.DIM,0))
        assertFalse(SettingsRegistry.validInt(PanelPreferences.DIM,81))
    }
}
