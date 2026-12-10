package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.VideoGesturePolicy
import com.yagay.xhongguo.SettingsKeys
import com.yagay.xhongguo.SettingsRegistry
import org.junit.Assert.*
import org.junit.Test

class VideoGesturePolicyTest {
    @Test fun oldPreferenceAndThreeModesRoundTrip() {
        assertEquals(VideoGesturePolicy.OFFICIAL,VideoGesturePolicy.read(false,false))
        assertEquals(VideoGesturePolicy.DISABLED,VideoGesturePolicy.read(true,false))
        for(mode in 0..2) {
            val values=VideoGesturePolicy.values(mode)
            assertEquals(mode,VideoGesturePolicy.read(values.getValue(SettingsKeys.DISABLE_DOUBLE_TAP),values.getValue(VideoGesturePolicy.REVEAL)))
            assertTrue(values.all { SettingsRegistry.validValue(it.key,it.value) })
        }
        assertTrue(SettingsRegistry.defaultBoolean(VideoGesturePolicy.MENU))
    }
    @Test fun orientationModesMigrateWithoutChangingTheOtherOrientation() {
        val p=VideoGesturePolicy
        val legacy=mapOf(SettingsKeys.DISABLE_DOUBLE_TAP to true,p.REVEAL to true,p.OLD_LANDSCAPE to true)
        assertEquals(p.TOGGLE,p.mode(p.PORTRAIT,legacy))
        assertEquals(p.COMMENT,p.mode(p.LANDSCAPE,legacy))
        val changed=legacy+mapOf(p.PORTRAIT to p.OFFICIAL)
        assertEquals(p.OFFICIAL,p.mode(p.PORTRAIT,changed))
        assertEquals(p.COMMENT,p.mode(p.LANDSCAPE,changed))
        val plan=com.yagay.xhongguo.SettingsTransaction.plan(legacy,mapOf(p.PORTRAIT to p.PLAY_PAUSE),com.yagay.xhongguo.SettingsTransaction.Mode.UPDATE)!!
        assertEquals(p.PLAY_PAUSE,plan.writes[p.PORTRAIT])
        assertEquals(p.COMMENT,plan.writes[p.LANDSCAPE])
        val restore=com.yagay.xhongguo.SettingsTransaction.plan(changed,legacy,com.yagay.xhongguo.SettingsTransaction.Mode.RESTORE)!!
        assertEquals(p.TOGGLE,restore.writes[p.PORTRAIT])
        assertEquals(p.COMMENT,restore.writes[p.LANDSCAPE])
        for(key in p.keys)for(mode in p.labels.indices) {
            assertTrue(SettingsRegistry.validValue(key,mode))
            assertEquals(mode,p.mode(key,p.values(key,mode)))
        }
    }
    @Test fun orientationsHaveIndependentDebounceAndSettings() {
        val gate=OrientationDoubleTapGate()
        assertTrue(gate.accept(false,1000,300))
        assertTrue(gate.accept(true,1050,300))
        assertFalse(gate.accept(false,1100,300))
        assertFalse(gate.accept(true,1100,300))
        val p=VideoGesturePolicy
        val original=mapOf(p.PORTRAIT to p.TOGGLE,p.LANDSCAPE to p.COMMENT)
        val plan=com.yagay.xhongguo.SettingsTransaction.plan(original,p.values(p.LANDSCAPE,p.PLAY_PAUSE),com.yagay.xhongguo.SettingsTransaction.Mode.UPDATE)!!
        assertFalse(p.PORTRAIT in plan.writes)
        assertEquals(p.TOGGLE,p.mode(p.PORTRAIT,original+plan.writes))
        assertEquals(p.PLAY_PAUSE,p.mode(p.LANDSCAPE,original+plan.writes))
    }
    @Test fun doubleTapCallbacksDoNotToggleTwice() {
        val gate=DoubleTapOnce()
        assertTrue(gate.accept(1000L,300L))
        assertFalse(gate.accept(1000L,300L))
        assertFalse(gate.accept(1190L,300L))
        assertTrue(gate.accept(1500L,300L))
    }
}
