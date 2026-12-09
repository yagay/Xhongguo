package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class PlaybackSpeedPolicyTest {
    @Test fun arbitraryHundredthsAreNotSnappedToPresets() {
        for(percent in 25..1000) {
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
        assertEquals(25,PlaybackSpeedPolicy.percent(.2f))
        assertEquals(800,PlaybackSpeedPolicy.percent(8f))
        assertEquals(1000,PlaybackSpeedPolicy.percent(20f))
        assertFalse(PlaybackSpeedPolicy.valid(.24f))
        assertFalse(PlaybackSpeedPolicy.valid(10.01f))
        assertFalse(PlaybackSpeedPolicy.validFor(4.01f,false))
        assertTrue(PlaybackSpeedPolicy.validFor(4.01f,true))
        assertEquals(4f,PlaybackSpeedPolicy.normalizeFor(8f,false),0f)
        assertEquals(8f,PlaybackSpeedPolicy.normalizeFor(8f,true),0f)
        assertEquals(4f,PlaybackSpeedPolicy.values(2,8f,false)[PlaybackSpeedPolicy.VALUE] as Float,0f)
        assertEquals(8f,PlaybackSpeedPolicy.values(2,8f,true)[PlaybackSpeedPolicy.VALUE] as Float,0f)
    }
    @Test fun allModesPreserveTheCustomValue() {
        for(mode in 0..2) {
            val values=PlaybackSpeedPolicy.values(mode,1.35f)
            assertEquals(mode,PlaybackSpeedPolicy.mode(values[PlaybackSpeedPolicy.ENABLED] as Boolean,values[PlaybackSpeedPolicy.LOCK] as Boolean))
            assertEquals(1.35f,values[PlaybackSpeedPolicy.VALUE] as Float,0.00001f)
        }
    }
}
