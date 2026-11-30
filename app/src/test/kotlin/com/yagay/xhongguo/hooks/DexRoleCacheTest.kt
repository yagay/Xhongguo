package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DexRoleCacheTest {
    @Test fun failureInOneRoleDoesNotInvalidateOthers() {
        val reuse=DexRoleCache.reusable(DexRoleCache.roles,setOf("menu-layout"))
        assertEquals(setOf("menu-layout"),DexRoleCache.requested(reuse,true))
        assertTrue(DexRoleCache.requested(reuse,false).isEmpty())
    }
    @Test fun surfaceFlagIsReevaluatedWhenExitContractChanges() {
        val reuse=DexRoleCache.reusable(DexRoleCache.roles,setOf("series-exit"))
        assertEquals(setOf("series-exit","surface-flag"),DexRoleCache.requested(reuse,true,true))
        assertEquals(setOf("series-exit"),DexRoleCache.requested(reuse,true,false))
    }
    @Test fun controllerDependsOnSelector() {
        val reuse=DexRoleCache.reusable(DexRoleCache.roles,setOf("selector"))
        assertEquals(setOf("selector","controller"),DexRoleCache.requested(reuse,true))
        assertTrue("prepared" in reuse)
    }
}
