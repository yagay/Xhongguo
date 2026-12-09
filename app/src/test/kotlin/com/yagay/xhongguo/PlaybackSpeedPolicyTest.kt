package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class PlaybackSpeedPolicyTest {
    @Test fun arbitraryHundredthsAreNotSnappedToPresets() {
        for(percent in 75..300) {
            val speed=percent/100f
            assertEquals(percent,PlaybackSpeedPolicy.percent(speed))
            assertEquals(speed,PlaybackSpeedPolicy.normalize(speed),0.00001f)
            assertTrue(PlaybackSpeedPolicy.valid(speed))
        }
        assertEquals(135,PlaybackSpeedPolicy.percent(1.35f))
        assertEquals("1.35",PlaybackSpeedPolicy.format(1.35f))
    }
    @Test fun invalidValuesAreSafe() {
        assertEquals(100,PlaybackSpeedPolicy.percent(Float.NaN))
        assertEquals(100,PlaybackSpeedPolicy.percent(Float.POSITIVE_INFINITY))
        assertEquals(75,PlaybackSpeedPolicy.percent(.2f))
        assertEquals(300,PlaybackSpeedPolicy.percent(8f))
        assertFalse(PlaybackSpeedPolicy.valid(.74f))
        assertFalse(PlaybackSpeedPolicy.valid(3.01f))
    }
    @Test fun allModesPreserveTheCustomValue() {
        for(mode in 0..2) {
            val values=PlaybackSpeedPolicy.values(mode,1.35f)
            assertEquals(mode,PlaybackSpeedPolicy.mode(values[PlaybackSpeedPolicy.ENABLED] as Boolean,values[PlaybackSpeedPolicy.LOCK] as Boolean))
            assertEquals(1.35f,values[PlaybackSpeedPolicy.VALUE] as Float,0.00001f)
        }
    }
}
