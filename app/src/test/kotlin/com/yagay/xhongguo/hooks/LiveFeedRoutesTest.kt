package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LiveFeedRoutesTest {
    @Test fun rejectsAmbiguousRoleIndependently() {
        val a=LiveFeedRoutes.Match("liveFirstData","a")
        val b=LiveFeedRoutes.Match("liveFirstData","b")
        val c=LiveFeedRoutes.Match("liveMoreData","renamed")
        assertEquals(listOf(c),LiveFeedRoutes.unique(listOf(a,b,c)))
        assertEquals(c,LiveFeedRoutes.Match.decode(c.encode()))
        assertNull(LiveFeedRoutes.Match.decode("unknown|method"))
    }
    @Test fun erasedSignaturesAreStable() {
        assertEquals("Ljava/util/List;",LiveFeedRoutes.descriptor(List::class.java))
        assertEquals("I",LiveFeedRoutes.descriptor(Integer.TYPE))
    }
}
