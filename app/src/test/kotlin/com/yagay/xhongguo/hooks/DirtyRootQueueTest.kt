package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DirtyRootQueueTest {
    @Test fun duplicateIdentityDoesNotConsumeCapacity() {
        val q=DirtyRootQueue<Any>(2)
        val a=Any();val b=Any();val c=Any()
        assertTrue(q.offer(a));assertTrue(q.offer(a));assertTrue(q.offer(b))
        assertFalse(q.offer(c))
        assertSame(a,q.take(1).single())
        assertTrue(q.offer(c))
        assertSame(b,q.take(1).single())
        assertSame(c,q.take(1).single())
        assertTrue(q.isEmpty())
    }
    @Test fun equalsIsNotIdentityAndClearDropsAllRoots() {
        val q=DirtyRootQueue<String>(2)
        val a=String(charArrayOf('a'));val b=String(charArrayOf('a'))
        assertEquals(a,b);assertNotSame(a,b)
        assertTrue(q.offer(a));assertTrue(q.offer(b))
        assertEquals(2,q.take(2).size)
        q.offer(a);q.clear();assertTrue(q.isEmpty())
    }
}
