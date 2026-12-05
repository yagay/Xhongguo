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
    @Test fun doubleTapCallbacksDoNotToggleTwice() {
        val gate=DoubleTapOnce()
        assertTrue(gate.accept(1000L,300L))
        assertFalse(gate.accept(1000L,300L))
        assertFalse(gate.accept(1190L,300L))
        assertTrue(gate.accept(1500L,300L))
    }
}
