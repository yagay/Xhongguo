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
        assertFalse(r.completeWait(next,engine))
        r.attempt();val verify=r.verifying(engine)!!
        assertTrue(r.pending)
        assertFalse(r.completeWait(next,engine))
        assertTrue(r.completeWait(verify,engine))
        assertFalse(r.completeWait(verify,engine))
        r.clear()
        assertFalse(r.completeWait(verify,engine))
        assertNull(r.ticket)
    }
}
