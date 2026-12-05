package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class SettingsExecutionCoreTest {
    @Test fun failedDependencyIsRetriedWithoutReplayingSuccessfulSubscribers() {
        val c=SettingsExecutionCore(listOf("ad","mine","audio"),mapOf("mine" to setOf("ad")))
        val calls=mutableListOf<String>();val failures=mutableListOf<String>()
        c.apply(setOf("ad","mine","audio"),{ calls.add(it);if(it=="ad")error("test") },{ f,_->failures.add(f) })
        assertEquals(listOf("ad","audio"),calls)
        assertEquals(listOf("ad"),failures)
        assertTrue(c.hasPending())
        calls.clear()
        c.apply(emptySet(),{ calls.add(it) },{ _,_->fail("unexpected") })
        assertEquals(listOf("ad","mine"),calls)
        assertFalse(c.hasPending())
    }
    @Test fun newerNestedRevisionSupersedesRemainingOldWork() {
        val c=SettingsExecutionCore(listOf("a","b","c"))
        val calls=mutableListOf<String>()
        c.apply(setOf("a","b"),{ feature->
            calls.add("old:"+feature)
            if(feature=="a")c.apply(setOf("a","c"),{ calls.add("new:"+it) },{ _,_->fail("unexpected") })
        },{ _,_->fail("unexpected") })
        assertEquals(listOf("old:a","new:a","new:b","new:c"),calls)
        assertFalse(c.hasPending())
    }
    @Test fun onlyRequestedSubscribersRunInOrder() {
        val c=SettingsExecutionCore(listOf(1,2,3))
        val calls=mutableListOf<Int>()
        c.apply(setOf(3,1),{ calls.add(it) },{ _,_->fail("unexpected") })
        assertEquals(listOf(1,3),calls)
    }
    @Test fun reportingFailureDoesNotAbortOtherSubscribers() {
        val c=SettingsExecutionCore(listOf("a","b"))
        val calls=mutableListOf<String>()
        c.apply(setOf("a","b"),{ feature->
            calls.add(feature)
            if(feature=="a")error("subscriber failed")
        },{ _,_->error("diagnostics unavailable") })
        assertEquals(listOf("a","b"),calls)
        assertTrue(c.hasPending())
        calls.clear()
        c.apply(emptySet(),{ calls.add(it) },{ _,_->fail("unexpected") })
        assertEquals(listOf("a"),calls)
        assertFalse(c.hasPending())
    }
}
