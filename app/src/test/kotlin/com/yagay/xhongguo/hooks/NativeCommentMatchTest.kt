package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeCommentMatchTest {
    @Test fun commentContractRoundTrip() {
        val match=NativeCommentAction.Match("com.example.NativeAgency","dispatch")
        assertEquals(match,NativeCommentAction.Match.decode(match.encode()))
    }
    @Test fun malformedContractRejected() {
        assertNull(NativeCommentAction.Match.decode("owner"))
        assertNull(NativeCommentAction.Match.decode("owner|"))
        assertNull(NativeCommentAction.Match.decode("owner|dispatch|other"))
    }
    @Test fun selectedHolderNotDecoderVidAuthorizesAgency() {
        assertTrue(NativeCommentAgencyPolicy.accepts(true,false,false,false,"business-vid",null))
        assertTrue(NativeCommentAgencyPolicy.accepts(false,true,true,true,"business-vid","business-vid"))
        assertFalse(NativeCommentAgencyPolicy.accepts(false,false,true,true,"business-vid","business-vid"))
        assertFalse(NativeCommentAgencyPolicy.accepts(true,true,true,false,"business-vid","business-vid"))
        assertFalse(NativeCommentAgencyPolicy.accepts(true,true,true,true,"business-vid","preloaded"))
        assertFalse(NativeCommentAgencyPolicy.accepts(false,true,false,false,"business-vid",null))
    }
    @Test fun cacheInvalidationStaysLocal() {
        val route=NativeCommentAction.ROUTE
        val reuse=DexRoleCache.reusable(DexRoleCache.roles,setOf(route))
        assertEquals(setOf(route),DexRoleCache.requested(reuse,true,true))
    }
}
