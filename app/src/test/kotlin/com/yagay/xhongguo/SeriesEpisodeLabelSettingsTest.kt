package com.yagay.xhongguo

import com.yagay.xhongguo.ui.SettingsSchema
import com.yagay.xhongguo.ui.SettingsGroups
import org.junit.Assert.*
import org.junit.Test

class SeriesEpisodeLabelSettingsTest {
    @Test fun labelBelongsToPlayerAppearanceNotTimelineOrCleanup() {
        val item=SettingsSchema.visibleItems.single { it.key=="series_current_episode_label" }
        assertEquals(SettingsCatalog.Page.DISPLAY,item.page)
        assertEquals("集数显示",SettingsGroups.groupName(item))
        assertFalse(SettingsGroups.direct(item))
        assertEquals("选集/合集入口显示当前集数",item.title)
        assertTrue(item.summary.contains("第12集"))
        assertTrue(com.yagay.xhongguo.ui.SettingsRowPolicy.showSummary(com.yagay.xhongguo.ui.SettingsRowPolicy.role(item,SettingsSchema.visibleItems),item))
        assertTrue(item.parents.isEmpty())
        assertFalse(SettingsCatalog.definition(item.key).defaultEnabled)
        assertTrue(SettingsSchema.search("选集").any { it.key==item.key })
    }
}
