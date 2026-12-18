package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class RuntimeSettingsValuesTest {
    @Test fun reparoRequiresBothSavedSwitchesAndValidTypes() {
        val key=com.yagay.xhongguo.SettingsKeys.BLOCK_HOST_HOTFIX
        assertFalse(HostHotfixPolicy.enabled(emptyMap<String,Any>()))
        assertFalse(HostHotfixPolicy.enabled(mapOf("master_on" to true)))
        assertFalse(HostHotfixPolicy.enabled(mapOf("master_on" to false,key to true)))
        assertFalse(HostHotfixPolicy.enabled(mapOf("master_on" to true,key to "true")))
        assertTrue(HostHotfixPolicy.enabled(mapOf("master_on" to true,key to true)))
    }
    @Test fun firstFrameNavigationUsesSavedSwitchesAndIndependentMallSetting() {
        val key="player_control_home_mine_nav"
        val saved=mapOf("master_on" to true,"page_navigation_custom" to true,key to true,
            "disable_shopping_mall" to true)
        val values=RuntimeSettingsValues(saved)
        assertEquals(setOf(key),NativeBottomTabCleaner.initialSelection(values,true))
        assertTrue(NativeBottomTabCleaner.initialSelection(values,false).isEmpty())
        val disabled=RuntimeSettingsValues(saved+("page_navigation_custom" to false))
        assertTrue(NativeBottomTabCleaner.initialSelection(disabled,true).isEmpty())
        assertTrue(RuntimeFeatureSettings.read(disabled).shoppingMall)
    }
    @Test fun allReadersSeeTheCapturedRevision() {
        val map=mutableMapOf<String,Any>("master_on" to true,"mini_window_ratio" to 2)
        val values=RuntimeSettingsValues(map)
        map["master_on"]=false
        map["mini_window_ratio"]=0
        assertTrue(values.getBoolean("master_on",false))
        assertEquals(2,values.getInt("mini_window_ratio",0))
        assertEquals(1f,values.getFloat("unknown",1f),0f)
    }
}
