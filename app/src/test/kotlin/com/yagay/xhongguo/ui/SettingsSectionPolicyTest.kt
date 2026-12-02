package com.yagay.xhongguo.ui

import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test

class SettingsSectionPolicyTest {
    @Test fun subsectionsCoverEveryItemExactlyOnce() {
        for(page in SettingsCatalog.categories+listOf(SettingsCatalog.Page.CONTROLS,SettingsCatalog.Page.MENUS)) {
            for(scope in PlayerControlPolicy.Scope.entries) {
                for(group in SettingsModel.page(page,scope).groups) {
                    val sections=SettingsModel.subsections(group,group.items)
                    assertEquals(group.items.map { it.key }.sorted(),sections.flatMap { it.items }.map { it.key }.sorted())
                }
            }
        }
    }
    @Test fun audioAndProgressAndMenuHaveSemanticSections() {
        val scope=PlayerControlPolicy.Scope.HOME
        val audio=SettingsModel.page(SettingsCatalog.Page.PLAYER,scope).groups.single { it.id.endsWith(":audio") }
        assertEquals(listOf("其他应用音频","通话","音频焦点"),SettingsModel.subsections(audio,audio.items).map { it.title })
        val progress=SettingsModel.page(SettingsCatalog.Page.DISPLAY,scope).groups.single { it.id.endsWith(":progress") }
        assertEquals(setOf("页面进度条","旧版兼容"),SettingsModel.subsections(progress,progress.items).map { it.title }.toSet())
        val menu=SettingsModel.page(SettingsCatalog.Page.MENUS,scope).groups.single { it.id.endsWith(":long_press") }
        assertTrue(SettingsModel.subsections(menu,menu.items).count { it.title.isNotBlank() }>=4)
        val ordinary=SettingsModel.page(SettingsCatalog.Page.CONTENT,scope).groups.single { it.id.endsWith(":shortcuts") }
        assertEquals(listOf(""),SettingsModel.subsections(ordinary,ordinary.items).map { it.title })
        assertEquals(setOf("位置与大小","文字外观","显示时机"),TimelinePreferences.keys.map(SettingsModel::timelineSection).toSet())
    }
    @Test fun tonalBlocksRemainDistinctAndLegibleInEveryPalette() {
        for(surface in listOf(0x15191F,0x111317,0xFFFFFF)) {
            val dark=surface!=0xFFFFFF
            val text=if(dark)0xF4F6FA else 0x19212B
            val secondary=if(dark)0xA9B2BF else 0x596574
            for(rgb in UiPalette.choices.flatMap { listOf(it.light,it.dark) }+listOf(0,0xFFFFFF,0x00FF00)) {
                val accent=UiPalette.readable(rgb,dark)
                for(parent in listOf(surface,UiPalette.expandedColors(surface,accent,secondary).body)) {
                    val colors=UiPalette.subsectionColors(parent,accent,text)
                    assertNotEquals(parent and 0xFFFFFF,colors.body and 0xFFFFFF)
                    assertTrue(UiPalette.contrast(colors.title,parent)>=4.5)
                    assertTrue(UiPalette.contrast(text,colors.body)>=4.5)
                }
            }
        }
    }
}
