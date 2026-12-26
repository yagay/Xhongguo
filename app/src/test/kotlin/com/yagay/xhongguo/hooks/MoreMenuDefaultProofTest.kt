package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class MoreMenuDefaultProofTest {
    @Test fun provesOnlyTheRegisterActuallyUsedByTheConstructor() {
        val writes = listOf(MoreMenuDefaultProof.Write(100, 34),
            MoreMenuDefaultProof.Write(104, 22, 12), MoreMenuDefaultProof.Write(108, 35, 34))
        assertEquals(100, MoreMenuDefaultProof.zeroOrigin(writes, 35))
        assertNull(MoreMenuDefaultProof.zeroOrigin(writes, 22))
        assertNull(MoreMenuDefaultProof.zeroOrigin(writes.drop(1), 35))
    }

    @Test fun refusesBranchesThatCanSkipTheDefaultAssignment() {
        assertTrue(MoreMenuDefaultProof.uninterrupted(100, 112, setOf(100, 114)))
        assertFalse(MoreMenuDefaultProof.uninterrupted(100, 112, setOf(104)))
        assertFalse(MoreMenuDefaultProof.uninterrupted(100, 112, setOf(112)))
    }
}
