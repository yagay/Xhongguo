package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DexRoleOutcomeTest {
    @Test fun separatesMissingAmbiguousAndRetryable() {
        assertEquals(DexRoleCache.Outcome.NO_MATCH,DexRoleCache.outcome(false,true,0,false))
        assertEquals(DexRoleCache.Outcome.AMBIGUOUS,DexRoleCache.outcome(false,true,2,false))
        assertFalse(DexRoleCache.outcome(false,false,1,false).terminal)
        assertFalse(DexRoleCache.outcome(true,true,1,true).terminal)
        assertEquals("J",DexTypeDescriptor.of(Long::class.javaPrimitiveType!!))
    }
}
