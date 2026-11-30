package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PublicationRevisionTest {
    @Test fun retriesFailureAndRejectsOldCompletion() {
        val p=PublicationRevision<String>{a,b->a==b}
        val a=p.offer("a",1)!!
        assertNull(p.offer("a",1))
        val b=p.offer("b",1)!!
        assertFalse(p.complete(a,false))
        assertNull(p.offer("b",1))
        assertTrue(p.complete(b,false))
        val retry=p.offer("b",1)!!
        assertTrue(p.complete(retry,true))
        assertNull(p.offer("b",1))
        assertNotNull(p.offer("b",2))
        p.invalidate()
        assertNotNull(p.offer("b",2))
    }
}
