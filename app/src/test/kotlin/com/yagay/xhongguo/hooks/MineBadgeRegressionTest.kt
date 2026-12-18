package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class MineBadgeRegressionTest {
    @Test fun directAndWrappedRootsBothOwnAnInertDot() {
        assertTrue(MineDotShape.accepts(true,false,true,true,false))
        assertTrue(MineDotShape.accepts(false,true,true,true,false))
        assertFalse(MineDotShape.accepts(false,false,true,true,false))
        assertFalse(MineDotShape.accepts(false,true,false,true,false))
        assertFalse(MineDotShape.accepts(false,true,true,false,false))
        assertFalse(MineDotShape.accepts(false,true,true,true,true))
    }

    @Test fun onlyTheDotRoleRequiresFieldEvidence() {
        val dot=NativeMineBadgePorts.Match(NativeMineBadgePorts.Kind.DOT,"Button","display","indicator")
        assertEquals(dot,NativeMineBadgePorts.Match.decode(dot.encode()))
        assertNull(NativeMineBadgePorts.Match.decode("DOT|Button|display"))
        assertNull(NativeMineBadgePorts.Match.decode("TEXT|Button|display|indicator"))
        for(kind in NativeMineBadgePorts.Kind.entries.filterNot { it==NativeMineBadgePorts.Kind.DOT }) {
            val match=NativeMineBadgePorts.Match(kind,"Button","display")
            assertEquals(match,NativeMineBadgePorts.Match.decode(match.encode()))
        }
    }
}
