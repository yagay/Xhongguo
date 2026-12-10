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
    @Test fun formerlyProtectedItemsAreAvailable() {
        assertTrue(MineMenuPolicy.protectedDrawer.all { it in MineMenuPolicy.drawer.values })
        assertEquals("创作者中心", MineMenuPolicy.drawerLabel("创作 中心"))
        assertFalse(MineMenuPolicy.confirmedShortcuts(setOf("订单")))
        assertTrue(MineMenuPolicy.confirmedShortcuts(setOf("订单", "游戏")))
    }
    @Test fun discoveredItemsAreOptIn() {
        val key = MineMenuPolicy.dynamicKey("新增入口")
        try {
            MineMenuPolicy.remember(listOf(key))
            assertEquals("新增入口", MineMenuPolicy.drawer[key])
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            assertEquals("hide_mine_drawer", FeatureAvailabilityPolicy.key(key))
        } finally { MineMenuPolicy.remember(emptyList()) }
    }
    @Test fun shortcutLabelsPreserveUnrelatedBusinessEntries() {
        assertEquals("订单", MineMenuPolicy.shortcutLabel("Order", ""))
        assertEquals("消息", MineMenuPolicy.shortcutLabel("Message", "新消息"))
        assertNull(MineMenuPolicy.shortcutLabel("Unknown", "福 利"))
        assertEquals("金币", MineMenuPolicy.shortcutLabel("Gold", "金币"))
        assertEquals("提现", MineMenuPolicy.shortcutLabel("Withdraw", "提现"))
        assertEquals("预约", MineMenuPolicy.shortcutLabel("Appointment", "追更"))
    }
    @Test fun newShortcutDiscoveryIsOptIn() {
        val key = MineMenuPolicy.shortcutKey("新增服务")
        try {
            MineMenuPolicy.remember(listOf(key))
            assertEquals("新增服务", MineMenuPolicy.shortcuts[key])
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            assertEquals("hide_mine_shortcuts", FeatureAvailabilityPolicy.key(key))
            assertFalse(MineMenuPolicy.isShortcutKey(MineMenuPolicy.shortcutKey("余额123")))
        } finally { MineMenuPolicy.remember(emptyList()) }
    }
    @Test fun discoveredNativeIdentitySurvivesTitleChanges() {
        val first=MineMenuPolicy.nativeDrawerRecord(123,"旧名称")!!
        val next=MineMenuPolicy.nativeDrawerRecord(123,"新名称")!!
        val key=MineMenuPolicy.dynamicKey(first)
        val shortcut=MineMenuPolicy.shortcutKey(MineMenuPolicy.nativeShortcutRecord("NewService","新入口")!!)
        try {
            MineMenuPolicy.remember(listOf(key,shortcut))
            assertEquals("旧名称",MineMenuPolicy.drawer[key])
            assertEquals("新入口",MineMenuPolicy.shortcuts[shortcut])
            assertEquals(MineMenuPolicy.recordToken(next),MineMenuPolicy.token(key))
            assertEquals("@enum:NewService",MineMenuPolicy.token(shortcut))
            assertNull(MineMenuPolicy.token(MineMenuPolicy.dynamicKey("新名称")))
        } finally { MineMenuPolicy.remember(emptyList()) }
    }

    @Test fun bothGroupsIndependentAndDefaultsOn() {
        for (key in MineMenuPolicy.shortcuts.keys) {
            assertEquals(listOf(if (key in AdCleanupPolicy.minePromotionKeys) AdCleanupPolicy.MASTER else "hide_mine_shortcuts"), SettingsCatalog.definition(key).parentKeys)
            assertEquals(key in MineMenuPolicy.legacyShortcuts, SettingsCatalog.definition(key).defaultEnabled)
        }
        for (key in MineMenuPolicy.drawer.keys) {
            assertEquals(listOf("hide_mine_drawer"), SettingsCatalog.definition(key).parentKeys)
            assertEquals(key in MineMenuPolicy.legacyDrawer, SettingsCatalog.definition(key).defaultEnabled)
        }
    }
}
