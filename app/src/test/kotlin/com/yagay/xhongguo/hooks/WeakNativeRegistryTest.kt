package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class WeakNativeRegistryTest {
    @Test fun equalButDistinctInstancesAreIndependentAndRetainState() {
        val first=String(charArrayOf('x'))
        val second=String(charArrayOf('x'))
        val registry=WeakNativeRegistry<Int>()
        assertTrue(registry.touch(first) { 1 })
        assertTrue(registry.touch(second) { 2 })
        assertFalse(registry.touch(first) { it ?: 0 })
        val snapshot=registry.snapshot()
        assertEquals(2,snapshot.size)
        assertSame(second,snapshot[0].first)
        assertEquals(2,snapshot[0].second)
        assertSame(first,snapshot[1].first)
        assertEquals(1,snapshot[1].second)
        assertFalse(registry.touch(null) { 3 })
    }
    @Test fun stateLookupUsesPhysicalOwnerAndReturnsLatestRevision() {
        val holder=String(charArrayOf('x'))
        val equalHolder=String(charArrayOf('x'))
        val previous=Any()
        val latest=Any()
        val registry=WeakNativeRegistry<Any>()
        registry.touch(holder) { previous }
        registry.touch(holder) { latest }
        assertSame(latest,registry.stateOf(holder))
        assertNull(registry.stateOf(equalHolder))
        registry.clear()
        assertNull(registry.stateOf(holder))
    }
}
