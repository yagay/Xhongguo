package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class AudioInterruptionSessionTest {
    @Test fun twoTransientSourcesKeepOriginalTicketAndCanAuthorizeLater() {
        val s=AudioInterruptionSession<String>()
        s.transient("first",false)
        s.transient("second",true)
        assertEquals("first",s.consumeAuthorized())
        assertNull(s.consumeAuthorized())
    }
    @Test fun delayedGainRetainsAuthorizationUntilExactTicketCommits() {
        val s=AudioInterruptionSession<Any>()
        val original=Any();val stale=Any()
        s.transient(original,true)
        assertSame(original,s.authorized())
        assertNull(s.consumeAuthorized(stale))
        s.transient(null,false)
        assertSame(original,s.authorized())
        assertSame(original,s.consumeAuthorized(original))
        assertNull(s.consumeAuthorized(original))
        s.transient(stale,true);s.permanent()
        assertNull(s.consumeAuthorized(stale))
    }
    @Test fun permanentInterruptionCannotBecomeTransient() {
        val s=AudioInterruptionSession<String>()
        s.transient("first",true)
        s.permanent()
        s.transient("second",true)
        assertNull(s.consumeAuthorized())
        s.reset()
        s.transient("third",true)
        assertEquals("third",s.consumeAuthorized())
    }
    @Test fun recentCandidateRequiresFreshValidEvidence() {
        val s=AudioInterruptionSession<String>()
        s.rememberRecent("one",1000)
        assertEquals("one",s.recent(6500) { true })
        assertNull(s.recent(6501) { true })
        assertNull(s.recent(2000) { false })
        s.clearRecent()
        assertNull(s.recentCandidate())
    }
}
