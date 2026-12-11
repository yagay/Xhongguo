package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class VideoFillRecoveryStateTest {
    @Test fun sameRendererAndModeAreReappliedAfterResume() {
        val view=Any()
        assertFalse(VideoFillRecoveryState.shouldLayout(view,view,1,1,false))
        assertTrue(VideoFillRecoveryState.shouldLayout(view,view,1,1,true))
        assertFalse(VideoFillRecoveryState.shouldLayout(view,view,0,0,true))
        assertTrue(VideoFillRecoveryState.shouldLayout(view,view,1,0,false))
        assertTrue(VideoFillRecoveryState.shouldLayout(view,Any(),1,1,false))
    }
    @Test fun oldResumeCannotCompleteNewActivityRecovery() {
        val state=VideoFillRecoveryState<Any>()
        val first=Any();val second=Any()
        val a=state.begin(first)
        val b=state.begin(second)
        assertFalse(state.pending(a,first))
        assertFalse(state.confirm(first))
        assertTrue(state.pending(b,second))
        assertTrue(state.confirm(second))
        assertFalse(state.pending(b,second))
    }
    @Test fun pauseCancelsPendingWork() {
        val state=VideoFillRecoveryState<Any>();val owner=Any()
        val ticket=state.begin(owner)
        state.cancel()
        assertFalse(state.pending(ticket,owner))
        assertFalse(state.awaiting(owner))
    }
}
