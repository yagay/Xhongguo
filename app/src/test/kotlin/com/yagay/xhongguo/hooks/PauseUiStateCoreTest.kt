package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PauseUiStateCoreTest {
    @Test fun samePageNewDecoderInvalidatesOldPauseEvenWhenStateIsUnchanged() {
        val a=Any();val c=PauseUiStateCore<Any>()
        val old=c.update(a,1,true,true)!!
        c.applied(old)
        val next=c.update(a,2,true,true)!!
        assertFalse(c.valid(old,a,2));assertFalse(c.applied(old))
        assertTrue(c.pending);assertTrue(c.valid(next,a,2))
    }
    @Test fun pendingPauseCannotCommitAfterResumeOrOwnerChange() {
        val a=Any();val b=Any();val c=PauseUiStateCore<Any>()
        val old=c.update(a,1,true,true)!!
        val next=c.update(b,2,false,true)!!
        assertFalse(c.applied(old));assertTrue(c.pending)
        assertTrue(c.applied(next));assertFalse(c.pending)
        assertNull(c.update(b,2,false,true))
        c.cancel();assertFalse(c.valid(next,b,2))
    }
}
