package com.yagay.xhongguo

import org.junit.Test
import org.junit.Assert.*

class MineMenuPolicyTest {
    @Test fun drawerNeedsMultipleIndependentAnchors() {
        assertFalse(MineMenuPolicy.confirmedDrawer(setOf("会员中心", "游戏中心", "我的钱包")))
        assertFalse(MineMenuPolicy.confirmedDrawer(setOf("设置", "会员中心")))
        assertTrue(MineMenuPolicy.confirmedDrawer(setOf("设置", "我的下载", "创作者中心")))
        assertTrue(MineMenuPolicy.confirmedDrawer(setOf("设置", "我的下载", "用户反馈")))
    }
    @Test fun protectedMenuItemsNeverSelected() {
        assertTrue(MineMenuPolicy.protectedDrawer.intersect(MineMenuPolicy.drawer.values.toSet()).isEmpty())
        assertEquals("创作者中心", MineMenuPolicy.drawerLabel("创作 中心"))
        assertFalse(MineMenuPolicy.confirmedShortcuts(setOf("订单")))
        assertTrue(MineMenuPolicy.confirmedShortcuts(setOf("订单", "游戏")))
    }
    @Test fun bothGroupsIndependentAndDefaultsOn() {
        for (key in MineMenuPolicy.shortcuts.keys) {
            assertEquals(listOf("hide_mine_shortcuts"), SettingsCatalog.definition(key).parentKeys)
            assertTrue(SettingsCatalog.definition(key).defaultEnabled)
        }
        for (key in MineMenuPolicy.drawer.keys) {
            assertEquals(listOf("hide_mine_drawer"), SettingsCatalog.definition(key).parentKeys)
            assertTrue(SettingsCatalog.definition(key).defaultEnabled)
        }
    }
}
