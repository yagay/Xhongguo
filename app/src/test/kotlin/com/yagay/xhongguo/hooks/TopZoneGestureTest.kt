package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class TopZoneGestureTest {
    private val p=TopZoneGesture.Decision.PASS
    private val c=TopZoneGesture.Decision.CANCEL_NATIVE
    private val b=TopZoneGesture.Decision.CONSUME
    @Test fun cancellationOccursOnceAndConsumesTailEvenWhenDisabled() {
        val g=TopZoneGesture()
        assertEquals(p,g.step(TopZoneGesture.Event.DOWN,100f,true,true))
        assertEquals(p,g.step(TopZoneGesture.Event.MOVE,150f,true,true))
        assertEquals(c,g.step(TopZoneGesture.Event.MOVE,170f,true,true))
        assertEquals(b,g.step(TopZoneGesture.Event.MOVE,190f,false,true))
        assertEquals(b,g.step(TopZoneGesture.Event.UP,190f,false,true))
        assertEquals(p,g.step(TopZoneGesture.Event.DOWN,400f,true,true))
        assertEquals(p,g.step(TopZoneGesture.Event.MOVE,600f,true,true))
    }
    @Test fun thresholdsScaleWithDensity() {
        val g=TopZoneGesture()
        assertEquals(p,g.step(TopZoneGesture.Event.DOWN,600f,true,true,3f))
        assertEquals(p,g.step(TopZoneGesture.Event.MOVE,750f,true,true,3f))
        assertEquals(c,g.step(TopZoneGesture.Event.MOVE,790f,true,true,3f))
    }
    @Test fun multiplePointersAndDifferentOwnersDoNotClaimAnUnstartedGesture() {
        val a=TopZoneGesture(); val other=TopZoneGesture()
        a.step(TopZoneGesture.Event.DOWN,10f,true,true)
        assertEquals(p,other.step(TopZoneGesture.Event.MOVE,200f,true,true))
        assertEquals(p,a.step(TopZoneGesture.Event.OTHER,10f,true,false))
        assertEquals(p,a.step(TopZoneGesture.Event.MOVE,200f,true,true))
    }
}
