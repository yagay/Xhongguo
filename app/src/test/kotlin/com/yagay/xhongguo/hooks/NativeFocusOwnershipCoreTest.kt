package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class NativeFocusOwnershipCoreTest {
    private data class Equal(val n:Int)
    @Test fun equalButDistinctClientsDoNotShareOwnership() {
        val c=NativeFocusOwnershipCore()
        val a=Equal(1);val b=Equal(1);val listener=Any()
        val first=c.granted(a,listener,1,true)
        val next=c.granted(b,listener,2,true)
        assertFalse(c.valid(first));assertSame(next,c.listener(listener))
        assertNull(c.abandon(a));assertSame(b,c.current()?.request)
    }
    @Test fun lateAbandonRetryCannotReplaceNewGrant() {
        val c=NativeFocusOwnershipCore();val a=Any();val b=Any()
        c.granted(a,a,1,true)
        val retirement=c.abandon(a)!!
        assertTrue(c.vacant(retirement))
        val next=c.granted(b,b,3,false)
        assertFalse(c.vacant(retirement));assertNull(c.listener(b))
        assertSame(next,c.current())
    }
}
