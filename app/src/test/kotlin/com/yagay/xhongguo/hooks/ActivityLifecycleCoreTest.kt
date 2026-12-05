package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ActivityLifecycleCoreTest {
    @Test fun oldNativeResumeAndPauseCannotOverwriteNewPage() {
        val a=Any();val b=Any();val c=ActivityLifecycleCore<Any>()
        val old=c.resume(a);val next=c.resume(b)
        assertFalse(c.valid(old,b))
        assertNull(c.pause(a,b));assertTrue(c.valid(next,b))
        c.destroy(a);assertTrue(c.valid(next,b))
        val pause=c.pause(b,b)!!
        assertFalse(c.valid(next,b));assertTrue(c.valid(pause,b))
    }
    @Test fun reentrantReplacementStopsGlobalButNotScopedCleanup() {
        var current=true
        val calls=mutableListOf<String>()
        val ports=listOf(
            LifecyclePortRouter.Port<Unit>("first",false) { calls.add("first");current=false },
            LifecyclePortRouter.Port<Unit>("old-global",false) { calls.add("old-global") },
            LifecyclePortRouter.Port<Unit>("scoped",true) { calls.add("scoped") })
        LifecyclePortRouter.dispatch(Unit,ports,{current}) { _,run->run() }
        assertEquals(listOf("first","scoped"),calls)
    }
}
