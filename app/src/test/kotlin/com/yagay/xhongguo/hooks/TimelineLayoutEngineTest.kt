package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.TimelineLayoutEngine.Padding
class TimelineLayoutEngineTest {
    private val original=Padding(48,0,48,0)
    @Test fun sameLayoutContractForFeedSeriesLandscape() {
        for((w,h) in listOf(1272 to 31,1272 to 48,2400 to 48)) {
            val p=TimelineLayoutEngine.plan(w,h,original,190,27,18,24,100,(w*.55).toInt(),true)!!
            assertEquals("right",p.side)
            assertTrue(p.box.top>=0 && p.box.bottom<=h)
            assertTrue(w-p.padding.right+24<=p.box.left)
            assertEquals(original.left,p.padding.left)
            assertTrue(TimelineLayoutEngine.validTrack(w,p.padding,(w-p.padding.left-p.padding.right).toFloat()))
        }
    }
    @Test fun preferenceUsesNativeEndWithoutSplittingTrack() {
        val left=TimelineLayoutEngine.plan(1272,31,original,190,27,18,24,0,700,true)!!
        assertEquals("left",left.side)
        assertTrue(left.box.right+24<=left.padding.left)
        val center=TimelineLayoutEngine.plan(1272,31,original.copy(left=260),190,27,18,24,50,700,true)!!
        assertEquals("left",center.side);assertEquals(0,center.reserve)
    }
    @Test fun noUnsafeFallbackOrTrackMutation() {
        assertNull(TimelineLayoutEngine.plan(1272,31,original,190,27,18,24,100,700,false))
        assertNull(TimelineLayoutEngine.plan(1272,20,original,190,27,18,24,100,700,true))
        assertNull(TimelineLayoutEngine.plan(500,31,original,300,27,18,24,100,300,true))
        assertFalse(TimelineLayoutEngine.validTrack(1272,original,400f))
        assertTrue(TimelineLayoutEngine.validTrack(1272,original,1176f))
    }
    @Test fun commonCompactInkAcrossNativeBandHeights() {
        val feed=TimelineLayoutEngine.fitInk(36f,3f,.78f,31,2)!!
        val series=TimelineLayoutEngine.fitInk(36f,3f,.78f,32,2)!!
        assertEquals(feed,series,0f);assertTrue(feed>=24)
        assertNull(TimelineLayoutEngine.fitInk(36f,3f,.78f,10,2))
    }
}
