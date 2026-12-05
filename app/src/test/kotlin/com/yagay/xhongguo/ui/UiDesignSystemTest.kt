package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.ModuleSettingsStore
import org.junit.Assert.*
import org.junit.Test

class UiDesignSystemTest {
    @Test fun allCategoriesHaveExactlyOneRootSection() {
        val pages=SettingsGroups.sections.flatMap { it.second }
        assertEquals(SettingsCatalog.categories.toSet(),pages.toSet())
        assertEquals(pages.size,pages.distinct().size)
    }
    @Test fun stablePaletteIdsAndValidation() {
        assertEquals("琥珀金",UiPalette.choice(0).name)
        assertEquals("系统动态取色",UiPalette.choice(1).name)
        assertEquals("青松绿",UiPalette.choice(UiPalette.DEFAULT).name)
        assertTrue(ModuleSettingsStore.validInt("ui_color",7))
        assertFalse(ModuleSettingsStore.validInt("ui_color",8))
        assertTrue(ModuleSettingsStore.validInt("ui_custom_rgb",0xFFFFFF))
        assertNull(UiPalette.parse("#xyzxyz"))
        assertEquals(0x287C68,UiPalette.parse("#287C68"))
    }
    @Test fun expandedRegionsUseDistinctColorsAndReadableHeaders() {
        val accents=UiPalette.choices.flatMap { listOf(it.light,it.dark) }+listOf(0,0xFFFFFF,0x00FF00,0xFF0000)
        for(surface in listOf(0x15191F,0x111317,0xFFFFFF)) {
            val dark=surface!=0xFFFFFF
            val secondary=if(dark)0xA9B2BF else 0x596574
            for(rgb in accents) {
                val palette=UiPalette.expandedColors(surface,UiPalette.readable(rgb,dark),secondary)
                assertNotEquals(surface,palette.header)
                assertNotEquals(surface,palette.body)
                assertNotEquals(palette.header,palette.body)
                assertTrue(UiPalette.contrast(palette.title,palette.header)>=4.5)
                assertTrue(UiPalette.contrast(palette.summary,palette.header)>=4.5)
                assertTrue(UiPalette.contrast(if(dark)0xF4F6FA else 0x19212B,palette.body)>=4.5)
            }
        }
    }
    @Test fun paletteContrastInLightAndDark() {
        for(rgb in UiPalette.choices.flatMap { listOf(it.light,it.dark) }+listOf(0,0xFFFFFF)) {
            for(dark in listOf(false,true)) {
                val color=UiPalette.readable(rgb,dark)
                assertTrue(UiPalette.contrast(color,if(dark)0x15191F else 0xFFFFFF)>=4.5)
                assertTrue(UiPalette.contrast(color,UiPalette.foreground(color))>=4.5)
            }
        }
    }
}
