package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.TimelinePreferences
import org.junit.Assert.*
import org.junit.Test

class TimelinePreviewPolicyTest {
    @Test fun sharedNativeReservationUsesEndAndRetainsContinuousTrack() {
        val p=TimelineLayoutEngine.Padding(3,0,3,0)
        val band=TimelineLayoutEngine.Box(0,0,360,12)
        for(preference in listOf(0,50,100)) {
            val result=TimelineLayoutEngine.nativePlan(360,12,p,80,10,1f,preference,true,band)!!
            assertEquals(if(preference==0)"left" else "right",result.side)
            assertTrue(360-result.padding.left-result.padding.right>=198)
            if(result.side=="left")assertTrue(result.box.right<result.padding.left)
            else assertTrue(result.box.left>360-result.padding.right)
        }
    }
    @Test fun previewAndRuntimeShareTimingPolicy() {
        assertTrue(TimelinePreferences.visible(0,true))
        assertTrue(TimelinePreferences.visible(0,false))
        assertTrue(TimelinePreferences.visible(1,true))
        assertFalse(TimelinePreferences.visible(1,false))
        assertFalse(TimelinePreferences.visible(2,true))
        assertTrue(TimelinePreferences.visible(2,false))
        assertFalse(TimelinePreferences.visible(0,true,false))
    }
}
