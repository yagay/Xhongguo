package com.yagay.xhongguo

import com.yagay.xhongguo.ui.SettingsSchema
import com.yagay.xhongguo.ui.SettingsGroups
import org.junit.Assert.*
import org.junit.Test

class SeriesEpisodeLabelSettingsTest {
    @Test fun labelBelongsToPlayerAppearanceNotTimelineOrCleanup() {
        val item=SettingsSchema.visibleItems.single { it.key=="series_current_episode_label" }
        assertEquals(SettingsCatalog.Page.DISPLAY,item.page)
        assertEquals("进度条与播放信息",SettingsGroups.groupName(item))
        assertFalse(SettingsGroups.direct(item))
        assertTrue(item.parents.isEmpty())
        assertFalse(SettingsCatalog.definition(item.key).defaultEnabled)
        assertTrue(SettingsSchema.search("选集").any { it.key==item.key })
    }
}
