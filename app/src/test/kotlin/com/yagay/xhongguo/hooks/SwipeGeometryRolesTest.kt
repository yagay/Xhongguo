package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SwipeGeometryRolesTest {
    @Test fun cacheKeepsActualBindLookupAndRejectsUnknownDimensionSemantics() {
        val a=SwipeGeometryRoles.Match("pr4.t","f","b","c")
        val b=SwipeGeometryRoles.Match("ww4.v","f","b","c")
        assertEquals(a,SwipeGeometryRoles.Match.decode(a.encode()))
        assertEquals(b,SwipeGeometryRoles.Match.decode(b.encode()))
        assertNull(SwipeGeometryRoles.Match.decode(b.copy(width="c",height="b").encode()))
    }
}
