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
    @Test fun onlyRequestedSubscribersRunInOrder() {
        val c=SettingsExecutionCore(listOf(1,2,3))
        val calls=mutableListOf<Int>()
        c.apply(setOf(3,1),{ calls.add(it) },{ _,_->fail("unexpected") })
        assertEquals(listOf(1,3),calls)
    }
}
