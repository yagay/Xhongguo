package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class SettingsModeDeltaTest {
    @Test fun ratioOrThemeIsNotAnOwnershipTransition() {
        assertFalse(RuntimeSettingsDelta.presentationModeChanged(setOf("mini_window_ratio","mini_audio_bar_theme")))
        assertTrue(RuntimeSettingsDelta.presentationModeChanged(setOf("in_app_mini_player")))
    }
    @Test fun controlMasterAndMenuChangesAreSeparated() {
        assertEquals(setOf(RuntimeSettingsDelta.Group.CLEANUP),RuntimeSettingsDelta.groups(setOf("player_controls_custom")))
        assertTrue(RuntimeSettingsDelta.groups(setOf("video_menu_hide_share","danmaku_click_menu_disable")).isEmpty())
    }
    @Test fun sharedChildWalkPreservesIndependentMasksAndLimit() {
        val tree=mapOf("root" to listOf("a","b"),"a" to listOf("c"))
        val seen=linkedMapOf<String,Int>()
        assertTrue(LegacyUiRules.walkChildren("root",LegacyUiRules.QUICK or LegacyUiRules.PROGRESS,
            {tree[it].orEmpty()},10) { v,mask->seen[v]=mask;if(v=="a")LegacyUiRules.QUICK else 0 })
        assertEquals(LegacyUiRules.PROGRESS,seen["c"])
        assertFalse(LegacyUiRules.walkChildren("root",1,{tree[it].orEmpty()},1) { _,_->0 })
    }
}
