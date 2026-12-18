package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativePresentationPortsTest {
    @Test fun badgeRolesAreIndependentAndCacheable() {
        val kinds=NativeMineBadgePorts.Kind.entries
        assertEquals(4,kinds.map { it.route }.toSet().size)
        for(kind in kinds) {
            val match=NativeMineBadgePorts.Match(kind,"host.Owner","render",
                if(kind==NativeMineBadgePorts.Kind.DOT)"indicator" else null)
            assertEquals(match,NativeMineBadgePorts.Match.decode(match.encode()))
            assertTrue(kind.route in DexRoleCache.roles)
        }
        assertNull(NativeMineBadgePorts.Match.decode("UNKNOWN|host.Owner|render"))
    }
    @Test fun factoryRoleIsIndependent() {
        val match=NativeBottomTabFactory.Match("host.Owner","create","host.Button")
        assertEquals(match,NativeBottomTabFactory.Match.decode(match.encode()))
        assertTrue(NativeBottomTabFactory.ROUTE in DexRoleCache.roles)
        assertNull(NativeBottomTabFactory.Match.decode("bad"))
    }
}
