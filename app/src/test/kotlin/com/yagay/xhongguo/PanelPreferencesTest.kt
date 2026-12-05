package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema
class PanelPreferencesTest {
    @Test fun settingsAreRegisteredAndConditional() {
        for(key in PanelPreferences.keys) {
            assertEquals(SettingsCatalog.Page.MODULE,SettingsCatalog.page(key))
            assertEquals(listOf(PanelPreferences.ENTRY),SettingsCatalog.definition(key).parentKeys)
            assertFalse(PanelPreferences.visible(key,false))
            assertTrue(PanelPreferences.visible(key,true))
            assertFalse(PanelPreferences.visible(key,true,false))
            assertFalse(PanelPreferences.visible(key,false,false))
            assertTrue(SettingsSchema.items.any { it.key==key })
            assertTrue(key in ModuleSettingsStore.BOOLEANS || key in ModuleSettingsStore.INTS)
        }
        assertTrue(PanelPreferences.visible(PanelPreferences.ENTRY,false))
    }
    @Test fun defaultsAndValidation() {
        assertEquals(90,PanelPreferences.defaultInt(PanelPreferences.HEIGHT))
        assertTrue(ModuleSettingsStore.validInt(PanelPreferences.HEIGHT,30))
        assertFalse(ModuleSettingsStore.validInt(PanelPreferences.HEIGHT,29))
        assertTrue(ModuleSettingsStore.validInt(PanelPreferences.DIM,0))
        assertFalse(ModuleSettingsStore.validInt(PanelPreferences.DIM,81))
    }
}
