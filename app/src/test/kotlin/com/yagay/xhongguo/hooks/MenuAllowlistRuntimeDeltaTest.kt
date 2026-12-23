package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.VideoMenuPolicy
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuAllowlistRuntimeDeltaTest {
    @Test fun changingAllowlistToggleReconfiguresVideoMenu() {
        val changed=setOf(VideoMenuPolicy.ALLOWLIST)
        assertTrue(RuntimeSettingsDelta.Feature.VIDEO_MENU in RuntimeSettingsDelta.configure(changed,false))
    }

    @Test fun changingMenuSelectionsStillReconfiguresVideoMenu() {
        val changed=setOf(VideoMenuPolicy.key("SPEED"))
        assertTrue(RuntimeSettingsDelta.Feature.VIDEO_MENU in RuntimeSettingsDelta.configure(changed,false))
    }
}
