package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.TimelineLayoutEngine.Box
import com.yagay.xhongguo.hooks.TimelineLayoutEngine.Padding

class TimelineVisibleBandTest {
    private val original=Padding(48,0,48,0)
    @Test fun clippedNativeFeedAndFullSeriesUseSameContract() {
        // Historical device log: 1272x48 native View, feed visible band 31px.
        for(clip in listOf(Box(0,0,1272,31),Box(0,17,1272,48),Box(0,0,1272,48))) {
            val band=TimelineLayoutEngine.usableBand(1272,48,clip,18)!!
            val p=TimelineLayoutEngine.plan(1272,48,original,190,25,18,12,100,700,true,band)!!
            assertTrue(clip.contains(p.box))
            assertTrue(1272-p.padding.right+12<=p.box.left)
            assertEquals(25,p.box.height)
        }
    }
    @Test fun horizontalClipIsIncludedInActualTrackReservation() {
        val clip=Box(40,17,1220,48)
        for(preference in listOf(0,100)) {
            val p=TimelineLayoutEngine.plan(1272,48,original,190,25,18,12,preference,700,true,clip)!!
            assertTrue(clip.contains(p.box))
            if(p.side=="left")assertTrue(p.box.right+12<=p.padding.left)
            else assertTrue(1272-p.padding.right+12<=p.box.left)
        }
    }
    @Test fun rejectOffscreenPreloadAndInsufficientInkHeight() {
        assertNull(TimelineLayoutEngine.usableBand(1272,48,Box(0,0,350,48),18))
        assertNull(TimelineLayoutEngine.usableBand(1272,48,Box(0,0,1272,5),18))
        assertNull(TimelineLayoutEngine.plan(1272,48,original,190,25,18,12,100,700,true,Box(0,0,1272,10)))
    }
}
