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
    @Test fun cacheInvalidationStaysLocal() {
        val route=NativeCommentAction.ROUTE
        val reuse=DexRoleCache.reusable(DexRoleCache.roles,setOf(route))
        assertEquals(setOf(route),DexRoleCache.requested(reuse,true,true))
    }
}
