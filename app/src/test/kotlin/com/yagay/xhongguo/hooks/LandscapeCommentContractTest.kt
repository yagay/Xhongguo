package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LandscapeCommentContractTest {
    @Test fun independentRoleDoesNotReusePortraitAgency() {
        assertNotEquals(NativeCommentAction.ROUTE,NativeLandscapeCommentAction.ROUTE)
        assertTrue(NativeLandscapeCommentAction.ROUTE in DexRoleCache.roles)
        val m=NativeLandscapeCommentAction.Match("sample.Owner","click")
        assertEquals(m,NativeLandscapeCommentAction.Match.decode(m.encode()))
        assertNull(NativeLandscapeCommentAction.Match.decode("sample.Owner"))
        assertNull(NativeLandscapeCommentAction.Match.decode("sample.Owner|"))
        val reused=DexRoleCache.reusable(DexRoleCache.roles,setOf(NativeLandscapeCommentAction.ROUTE))
        assertTrue(NativeCommentAction.ROUTE in reused)
        assertEquals(setOf(NativeLandscapeCommentAction.ROUTE),DexRoleCache.requested(reused,true,true))
    }
}
