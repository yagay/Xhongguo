package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SwipeGeometryRolesTest {
    @Test fun cacheKeepsTheLookupAndWidthHeightOrderFromTheBind() {
        val a=SwipeGeometryRoles.Match("pr4.t","f","b","c")
        val b=SwipeGeometryRoles.Match("ww4.v","f","b","c")
        assertEquals(a,SwipeGeometryRoles.Match.decode(a.encode()))
        assertEquals(b,SwipeGeometryRoles.Match.decode(b.encode()))
        val renamed=b.copy(width="c",height="a")
        assertEquals(renamed,SwipeGeometryRoles.Match.decode(renamed.encode()))
        assertNull(SwipeGeometryRoles.Match.decode(b.copy(width="c",height="c").encode()))
    }
}
