package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class RenderBaselineIdentityTest {
    @Test fun rejectsReusedDecoderAndOtherWrapper() {
        val w=Any();val e=Any()
        val b=RenderBaselineIdentity(w,e,"episode1",3)
        assertTrue(b.matches(w,e,"episode1",3))
        assertFalse(b.matches(w,e,"episode2",3))
        assertFalse(b.matches(w,e,"episode1",4))
        assertFalse(b.matches(Any(),e,"episode1",3))
        assertFalse(b.matches(w,Any(),"episode1",3))
        assertTrue(b.owns(w,e))
    }
    @Test fun permitsEarlyObservationAndRetiredOwnerCleanupWithSameVideo() {
        val w=Any();val e=Any()
        assertTrue(RenderBaselineIdentity(w,e,"episode",null).matches(w,e,"episode",4))
        assertTrue(RenderBaselineIdentity(w,e,"episode",4).matches(w,e,"episode",null))
        assertFalse(RenderBaselineIdentity(w,e,"episode",4).matches(w,e,null,null))
    }

    @Test fun deferredObservationCannotMoveAcrossAPlaybackRevision() {
        val wrapper=Any();val engine=Any()
        val confirmed=RenderBaselineIdentity(wrapper,engine,"episode",3)
        assertTrue(confirmed.matchesDeferred(wrapper,engine,"episode",3))
        assertFalse(confirmed.matchesDeferred(wrapper,engine,"episode",4))
        assertFalse(confirmed.matchesDeferred(wrapper,engine,"episode",null))
        assertFalse(RenderBaselineIdentity(wrapper,engine,"episode",null).matchesDeferred(wrapper,engine,"episode",3))
    }
}
