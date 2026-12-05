package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class UiCleanupCoreTest {
    @Test fun oldPageCompletionCannotRearmNewPageWork() {
        val a=Any();val b=Any();val c=UiCleanupCore<Any,Any>(4)
        c.full(a,2000)
        val old=c.begin(a,2100)!!
        c.full(a,2101)
        c.dirty(b,Any(),2102) { x,y->x===y }
        c.finish(old,2200,true)
        assertFalse(c.owns(a));assertTrue(c.owns(b));assertEquals(2182L,c.nextAt())
        assertFalse(c.begin(b,2182)!!.full)
    }
    @Test fun invalidationDuringFullPassSurvivesAndIsBounded() {
        val a=Any();val c=UiCleanupCore<Any,Any>(2)
        c.full(a,2000);val first=c.begin(a,2100)!!
        assertTrue(first.full)
        c.full(a,2101)
        val root=Any()
        c.dirty(a,root,2101) { x,y->x===y }
        c.finish(first,2200,false)
        val dirty=c.begin(a,2281)!!
        assertFalse(dirty.full);assertSame(root,dirty.roots.single())
        c.finish(dirty,2281,false)
        assertEquals(3200L,c.nextAt())
    }
    @Test fun canceledPassCannotPublishRetry() {
        val a=Any();val c=UiCleanupCore<Any,Any>(2)
        c.full(a,2000);val old=c.begin(a,2100)!!
        c.cancel();c.finish(old,2200,true)
        assertNull(c.nextAt())
    }
}
