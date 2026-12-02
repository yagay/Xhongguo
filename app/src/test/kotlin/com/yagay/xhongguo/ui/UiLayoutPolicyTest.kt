package com.yagay.xhongguo.ui
import com.yagay.xhongguo.*
import org.junit.Assert.*
import org.junit.Test
class UiLayoutPolicyTest {
    @Test fun accessibleDensityAndSwitchTrack() {
        for(compact in listOf(true,false)) {
            val m=UiMetrics.forDensity(compact)
            assertTrue(m.touchTarget>=48 && m.compactRowHeight>=48 && m.rowHeight>=m.compactRowHeight)
        }
        for(rgb in UiPalette.choices.flatMap { listOf(it.light,it.dark) }+listOf(0,0xFFFFFF))
            assertTrue(UiPalette.contrast(UiPalette.switchTrack(rgb),0xFFFFFF)>=3.0)
        for(rgb in UiPalette.choices.flatMap { listOf(it.light,it.dark) }) {
            assertTrue(UiPalette.contrast(rgb,UiPalette.foreground(rgb))>=4.5)
        }
    }
    @Test fun sharedExpansionAndIconTargets() {
        val state=SingleExpandedGroup()
        state.toggle("a");state.toggle("b");assertEquals("b",state.group)
        state.toggle("b");assertNull(state.group)
        for(compact in listOf(true,false)) {
            val m=UiMetrics.forDensity(compact)
            assertTrue(m.buttonIcon<m.touchTarget && m.touchTarget>=48)
        }
    }
    @Test fun navigationAndMineHaveDistinctGroups() {
        val groups=SettingsGroups.groups(SettingsCatalog.Page.CONTENT,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        val nav=groups.single { it.title=="底部导航" }
        assertTrue(nav.items.any { it.key==PlayerControlPolicy.NAVIGATION_MASTER })
        assertTrue(nav.items.any { it.key=="disable_shopping_mall" && it.parents.isEmpty() })
        assertFalse(nav.items.any { it.key=="pull_refresh" })
        assertTrue(SettingsGroups.collapsible(SettingsCatalog.Page.CONTENT,nav))
        assertFalse(groups.any { it.title=="首页功能" })
        assertTrue(SettingsGroups.counted(nav.items).any { it.key=="disable_shopping_mall" })
        assertFalse(SettingsGroups.counted(nav.items).any { it.key==PlayerControlPolicy.NAVIGATION_MASTER })
        assertTrue(groups.filter { it.title in setOf("快捷入口","侧边菜单") }.all { SettingsGroups.sectionLabel(SettingsCatalog.Page.CONTENT,it)=="我的页面" })
    }
}
