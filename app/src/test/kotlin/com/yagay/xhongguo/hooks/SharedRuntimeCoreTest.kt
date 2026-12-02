package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class SharedRuntimeCoreTest {
    @Test fun equalValueCannotCompleteReplacement() {
        data class Request(val value:Int)
        val slot=RequestSlot<Request>();val old=Request(1);val next=Request(1)
        assertTrue(slot.begin(old));assertFalse(slot.begin(next));slot.replace(next)
        assertFalse(slot.finish(old));assertTrue(slot.finish(next))
    }
    @Test fun scopedCleanupSurvivesStaleGlobalPort() {
        val observed=mutableListOf<String>()
        val ports=listOf("stale","cleanup")
        OrderedPortExecution.dispatch(ports,{it},{it=="cleanup"},false,{_,work->work()}) { observed.add(it) }
        assertEquals(listOf("cleanup"),observed)
    }
    @Test fun adaptersCannotNavigateConcurrently() {
        val gate=EpisodeNavigationTransaction.Gate()
        val a=EpisodeNavigationTransaction<Any>(gate);val b=EpisodeNavigationTransaction<Any>(gate)
        val first=Any();val second=Any()
        try {
            assertTrue(a.begin(first));assertFalse(b.begin(second))
            assertTrue(a.finish(first));assertTrue(b.begin(second))
            a.reset();assertTrue(gate.busy());assertSame(second,b.current())
        } finally {a.reset();b.reset()}
    }
    @Test fun weakRegistryRetainsObservationOrderWithoutNativeEquality() {
        data class Equal(val value:Int)
        val a=Equal(1);val b=Equal(1);val store=WeakIdentityStore<Equal,Int>()
        store.touch(a){1};store.touch(b){2};store.touch(a){it!!+2}
        assertSame(b,store.keys().first());assertSame(a,store.keys().last())
        store.trimOldest(1);assertNull(store[b]);assertEquals(3,store[a])
    }
}
