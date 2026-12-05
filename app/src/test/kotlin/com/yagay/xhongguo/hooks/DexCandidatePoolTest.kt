package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class DexCandidatePoolTest {
    private fun inventory(vararg names:String)=DexSignatureIndex.Inventory(emptyList(),emptyList(),emptyList(),
        emptyList(),names.toList(),emptySet())
    @Test fun dedupAcrossSplitsAndRejectIncompleteRole() {
        val failed=linkedSetOf<String>()
        val pool=DexCandidatePool("prepared",2) { it.prepared }
        pool.collect(inventory("a"),failed)
        pool.collect(inventory("a"),failed)
        assertEquals("a",pool.unique(failed) { true })
        pool.collect(inventory("b"),failed)
        assertNull(pool.unique(failed) { true })
        pool.collect(inventory("c"),failed)
        assertTrue("prepared" in failed)
        assertTrue(pool.values().isEmpty())
        pool.collect(inventory("d"),failed)
        assertTrue(pool.values().isEmpty())
    }
}
