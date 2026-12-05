package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LiveFeedRoutesTest {
    @Test fun rawConverterRequiresTheRoomAndResearchFromTheSameModelAndAppendsItsCopy() {
        val branches=listOf(0x8f)
        val models=listOf(LiveFeedRoutes.Register(0x9b,6))
        val rooms=listOf(LiveFeedRoutes.Read(0x9d,7,0))
        val research=listOf(LiveFeedRoutes.Read(0x9f,8,0))
        val copies=listOf(LiveFeedRoutes.Invocation(0xa1,listOf(6,7,8)))
        val adds=listOf(LiveFeedRoutes.Invocation(0xb0,listOf(2,6)))
        assertTrue(LiveFeedRoutes.hasRawConversion(branches,models,rooms,research,copies,adds))
        assertFalse(LiveFeedRoutes.hasRawConversion(branches,models,rooms,
            listOf(research.single().copy(receiver=1)),copies,adds))
        assertFalse(LiveFeedRoutes.hasRawConversion(branches,models,rooms,research,copies,
            listOf(adds.single().copy(args=listOf(2,9)))))
        val role=LiveFeedRoutes.Match(LiveFeedRoutes.RAW_ROUTE,"renamed",LiveFeedRoutes.RAW_OWNER_PREFIX+"NewOwner")
        assertEquals(role,LiveFeedRoutes.Match.decode(role.encode()))
        assertNull(LiveFeedRoutes.Match.decode(role.copy(owner="outside.Feed").encode()))
    }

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
