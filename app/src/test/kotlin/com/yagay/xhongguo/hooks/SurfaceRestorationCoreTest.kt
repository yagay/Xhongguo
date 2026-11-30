package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SurfaceRestorationCoreTest {
    @Test fun failuresRetainOrderingAndBlockNewMutation() {
        val c=SurfaceRestorationCore<Any>();val a=Any();val b=Any()
        c.offer(a);c.offer(a);c.offer(b)
        val seen=mutableListOf<Any>()
        assertFalse(c.drain { seen.add(it);false })
        assertEquals(listOf(a),seen)
        seen.clear()
        assertTrue(c.drain { seen.add(it);true })
        assertEquals(listOf(a,b),seen)
        assertTrue(c.drain { fail("already restored");false })
    }
    @Test fun recursiveDrainDoesNotRetireActiveRestore() {
        val c=SurfaceRestorationCore<Any>();val a=Any()
        c.offer(a)
        assertTrue(c.drain { assertFalse(c.drain { true });true })
    }
}
