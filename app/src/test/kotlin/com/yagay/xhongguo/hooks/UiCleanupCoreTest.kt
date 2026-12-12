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
    @Test fun playbackLayoutHintsNeverRepeatAnEstablishedFullPass() {
        val a=Any();val c=UiCleanupCore<Any,Any>(4)
        c.hint(a,2000,eventDriven=true)
        val initial=c.begin(a,2100)!!
        c.finish(initial,2200,false,eventDriven=true)
        for(t in 2300L..22000L step 100L)c.hint(a,t,eventDriven=true)
        assertNull(c.nextAt())
        c.full(a,23000)
        assertTrue(c.begin(a,23100)!!.full)
    }
    @Test fun playbackDirtyFallbackIsBoundedButExplicitReconcileIsImmediate() {
        val a=Any();val c=UiCleanupCore<Any,Any>(4)
        c.full(a,2000);c.finish(c.begin(a,2100)!!,2200,false,eventDriven=true)
        c.dirty(a,Any(),2300,eventDriven=true) { x,y->x===y }
        val local=c.begin(a,2380)!!
        assertFalse(local.full)
        c.finish(local,2400,true,eventDriven=true)
        assertEquals(17200L,c.nextAt())
        c.full(a,2500)
        assertEquals(3200L,c.nextAt())
    }
    @Test fun playbackDirtyWorkUsesOneRootPerPass() {
        val a=Any();val c=UiCleanupCore<Any,Any>(4)
        val roots=listOf(Any(),Any(),Any())
        roots.forEach { c.dirty(a,it,2000,eventDriven=true) { x,y->x===y } }
        val first=c.begin(a,2080,eventDriven=true)!!
        assertEquals(1,first.roots.size)
        assertSame(roots.first(),first.roots.single())
        c.finish(first,2090,false,eventDriven=true)
        assertEquals(2138L,c.nextAt())
        assertSame(roots[1],c.begin(a,2138,eventDriven=true)!!.roots.single())
    }
    @Test fun independentControlSliceYieldsAtTimeBudget() {
        var clock=0L;var completed=0
        val steps=sequence<Unit> { repeat(10) { clock+=2;completed++;yield(Unit) } }.iterator()
        assertFalse(ControlScanSlice.advance(steps,{clock},4L,96))
        assertEquals(2,completed)
        assertFalse(ControlScanSlice.advance(steps,{clock},4L,96))
        assertEquals(4,completed)
        while(!ControlScanSlice.advance(steps,{clock},4L,96))Unit
        assertEquals(10,completed)
    }
    @Test fun independentControlSliceAlsoLimitsFastSteps() {
        var completed=0
        val steps=sequence<Unit> { repeat(5) { completed++;yield(Unit) } }.iterator()
        assertFalse(ControlScanSlice.advance(steps,{0L},4L,2))
        assertEquals(2,completed)
        assertFalse(ControlScanSlice.advance(steps,{0L},4L,2))
        assertTrue(ControlScanSlice.advance(steps,{0L},4L,2))
        assertEquals(5,completed)
    }
    @Test fun canceledPassCannotPublishRetry() {
        val a=Any();val c=UiCleanupCore<Any,Any>(2)
        c.full(a,2000);val old=c.begin(a,2100)!!
        c.cancel();c.finish(old,2200,true)
        assertNull(c.nextAt())
    }
}
