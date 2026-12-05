package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class OptionalWorkLoopTest {
    @Test fun coalescesLatestPayloadWithoutPostponingDeadline() {
        var now=0L;var busy=0L;var done=0
        val due=mutableListOf<Long?>();val result=mutableListOf<String>()
        val l=OptionalWorkLoop<String>({now},{busy},{due.add(it)},{throw it},{done++})
        l.submit("ui",10,Runnable{result.add("old")})
        l.submit("ui",30,Runnable{result.add("latest")})
        assertEquals(listOf(10L),due)
        now=10;busy=25;l.drain()
        assertEquals(35L,due.last())
        assertTrue(result.isEmpty())
        now=35;busy=0;l.drain()
        assertEquals(listOf("latest"),result)
        assertEquals(1,done)
    }
    @Test fun callbackMayQueueNextTaskAndFailureDoesNotBreakTheLoop() {
        var now=0L;var done=0;var errors=0
        val due=mutableListOf<Long?>()
        val l=OptionalWorkLoop<String>({now},{0},{due.add(it)},{errors++},{done++})
        l.submit("one",0,Runnable {
            l.submit("two",5,Runnable{})
            throw IllegalStateException("failure")
        })
        l.drain()
        assertEquals(1,errors)
        assertEquals(1,done)
        assertEquals(5L,due.last())
        now=5;l.drain()
        assertEquals(2,done)
        assertFalse(l.pending("two"))
    }
}
