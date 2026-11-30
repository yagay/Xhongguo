package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ExternalAudioRecoveryTest {
    @Test fun activeSignalInvalidatesOldRecoveryWithoutLosingTicket() {
        val r=ExternalAudioRecovery<Any>(); val engine=Any()
        r.remember(engine);r.quiet(100)
        val old=r.schedule(engine)!!
        r.active();r.invalidate()
        assertFalse(r.completeWait(old,engine))
        assertSame(engine,r.ticket)
        assertEquals(0L,r.quietSince)
        r.quiet(200)
        val next=r.schedule(engine)!!
        assertTrue(r.completeWait(next,engine))
        r.attempt();r.verifying()
        assertTrue(r.pending)
        r.clear()
        assertFalse(r.completeWait(next,engine))
        assertNull(r.ticket)
    }
}
