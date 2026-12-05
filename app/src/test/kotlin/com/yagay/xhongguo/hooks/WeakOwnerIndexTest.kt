package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class WeakOwnerIndexTest {
    @Test fun distinctOwnersAndIdempotentClaims() {
        val index=WeakOwnerIndex<Any>()
        val view=Any()
        val second=Any()
        index.add("legacy",view)
        index.add("legacy",view)
        index.add("legacy",second)
        index.add("independent",view)
        assertEquals(setOf(view,second),index.snapshot("legacy").toSet())
        index.remove("legacy",view)
        assertEquals(listOf(second),index.snapshot("legacy"))
        assertEquals(listOf(view),index.snapshot("independent"))
        index.remove("legacy",second)
        assertFalse(index.active("legacy"))
        assertTrue(index.active("independent"))
        index.remove("independent",view)
        assertFalse(index.active("independent"))
    }
}
