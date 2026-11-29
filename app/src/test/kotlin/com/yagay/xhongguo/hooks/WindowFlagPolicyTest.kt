package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowFlagPolicyTest {
    @Test fun restoringStatusBitsPreservesNavigationAndHostBits() {
        val original=0b1001
        val active=0b1110
        assertEquals(0b1101,WindowFlagPolicy.restore(active,original,0b0011))
    }
}
