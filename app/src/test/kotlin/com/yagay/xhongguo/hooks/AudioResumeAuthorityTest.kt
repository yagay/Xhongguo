package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class AudioResumeAuthorityTest {
    private data class Ticket(val generation:Int)
    @Test fun overlappingSourcesUseOneCanonicalTicket() {
        val a=AudioResumeAuthority<Ticket> { x,y->x.generation==y.generation }
        val original=Ticket(1)
        a.transient(original,false)
        a.transient(Ticket(1),true)
        assertSame(original,a.grant()?.ticket)
        val focus=a.grant()!!
        a.rememberExternal(Ticket(1))
        assertSame(original,a.grant()?.ticket)
        assertEquals(AudioResumeAuthority.Source.EXTERNAL,a.grant()?.source)
        a.finish(focus,true)
        assertNotNull(a.grant())
        a.finish(a.grant()!!,true)
        assertNull(a.grant())
    }
    @Test fun permanentLossRetiresTransientGrantButPreservesAuthorizedExternalRecovery() {
        val a=AudioResumeAuthority<Ticket> { x,y->x.generation==y.generation }
        val t=Ticket(1)
        a.transient(t,true);a.rememberExternal(t);a.permanent()
        assertEquals(AudioResumeAuthority.Source.EXTERNAL,a.grant()?.source)
        a.clearExternal();a.transient(t,true)
        assertNull(a.grant())
        a.clearAll();a.transient(t,true)
        assertEquals(AudioResumeAuthority.Source.INTERRUPT,a.grant()?.source)
    }
    @Test fun stalePlaybackGrantCannotFinishReplacement() {
        val a=AudioResumeAuthority<Ticket> { x,y->x.generation==y.generation }
        a.transient(Ticket(1),true);val old=a.grant()!!
        a.rememberExternal(Ticket(2));val replacement=a.grant()!!
        a.finish(old,true)
        assertSame(replacement.ticket,a.grant()?.ticket)
        a.quiet(200);a.attemptExternal();assertEquals(1,a.externalAttempts)
        a.active();assertEquals(0L,a.quietSince)
        a.finish(replacement,true);assertNull(a.grant())
    }
    @Test fun recentCandidateExpiresIndependently() {
        val a=AudioResumeAuthority<String> { x,y->x==y }
        a.rememberRecent("one",1000)
        assertEquals("one",a.recent(6500) { true })
        assertNull(a.recent(6501) { true })
        assertNull(a.recent(2000) { false })
        a.clearRecent();assertNull(a.recentCandidate())
    }
}
