package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SwipeReleaseRolesTest {
    @Test fun cacheKeepsNamedRolesAndRejectsAmbiguousFieldAliases() {
        val m=SwipeReleaseRoles.Match("X0","b","C3","B","f","g","P","Q","b","f25.l","b","a")
        assertEquals(m,SwipeReleaseRoles.Match.decode(m.encode()))
        assertNull(SwipeReleaseRoles.Match.decode(m.copy(next="f").encode()))
        assertNull(SwipeReleaseRoles.Match.decode(m.copy(callback="P").encode()))
        assertNull(SwipeReleaseRoles.Match.decode("X0|b"))
    }
}
