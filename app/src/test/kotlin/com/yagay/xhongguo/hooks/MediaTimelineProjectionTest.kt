package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class MediaTimelineProjectionTest {
    @Test fun keepsVerifiedValuesAndRejectsInvalidSamples() {
        val p=MediaTimelineProjection()
        p.accept(10000,10500,60,1.5f)
        assertEquals(10000L,p.position)
        assertEquals(6000L,p.buffered)
        p.accept(0,20000,101,Float.NaN)
        assertEquals(10000L,p.duration)
        assertEquals(10000L,p.position)
        assertEquals(1.5f,p.speed,0f)
        p.reset()
        assertEquals(-1L,p.position)
        assertEquals(1.5f,p.speed,0f)
        p.reset(true)
        assertEquals(1f,p.speed,0f)
    }
}
