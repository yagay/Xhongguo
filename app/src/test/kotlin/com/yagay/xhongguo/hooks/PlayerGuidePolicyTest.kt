package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.SettingsRegistry
import com.yagay.xhongguo.ui.SettingsSchema
import org.junit.Assert.*
import org.junit.Test

class PlayerGuidePolicyTest {
    @Test fun onlyExplicitGuideLabelsAndPresentationEvidenceMatch() {
        assertEquals("collect",PlayerGuidePolicy.popupKind(listOf("添加收藏"),true,false,0))
        assertEquals("image-search",PlayerGuidePolicy.popupKind(listOf("搜图"),false,true,0))
        assertNull(PlayerGuidePolicy.popupKind(listOf("收藏成功"),true,true,0))
        assertNull(PlayerGuidePolicy.popupKind(listOf("已收藏"),true,true,0))
        assertNull(PlayerGuidePolicy.popupKind(listOf("搜图","取消"),true,true,1))
        assertNull(PlayerGuidePolicy.popupKind(listOf("添加收藏"),false,false,0))
        assertNull(PlayerGuidePolicy.popupKind(listOf("添加收藏"),true,true,2))
        assertFalse(PlayerGuidePolicy.marker("android.widget.Toast"))
        assertTrue(PlayerGuidePolicy.marker("ImageSearchTips"))
    }
    @Test fun bothScopesHaveIndependentDefaultOffSettings() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            val key=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.GUIDE_BUBBLES).key
            assertTrue(SettingsSchema.visibleItems.any { it.key==key })
            assertFalse(SettingsRegistry.defaultBoolean(key))
        }
    }
}
