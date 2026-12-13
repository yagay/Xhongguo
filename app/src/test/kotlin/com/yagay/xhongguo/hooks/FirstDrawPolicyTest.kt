package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class FirstDrawPolicyTest {
    @Test fun layoutRetryIsBoundedAndNeverLoopsEveryFrame() {
        assertTrue(FirstDrawPolicy.retryLayout(100,0,2))
        assertFalse(FirstDrawPolicy.retryLayout(116,100,2))
        assertFalse(FirstDrawPolicy.retryLayout(180,100,13))
        assertTrue(FirstDrawPolicy.retryLayout(180,100,3))
    }
    @Test fun essentialWorkAllowsSeveralRegionsWithoutNavigationCooldown() {
        assertEquals(8,FirstDrawPolicy.MAX_EARLY_REGIONS)
        assertTrue(FirstDrawPolicy.canProcess(0,100,100))
        assertTrue(FirstDrawPolicy.canProcess(4,100,107))
        assertFalse(FirstDrawPolicy.canProcess(4,100,108))
        assertFalse(FirstDrawPolicy.canProcess(8,100,100))
        assertTrue(FirstDrawPolicy.retryRemaining(false,12))
        assertFalse(FirstDrawPolicy.retryRemaining(true,12))
        assertFalse(FirstDrawPolicy.retryRemaining(false,21))
    }
    @Test fun largeHierarchyIsDeferredToSettledReconciliation() {
        assertTrue(FirstDrawPolicy.withinLimit(900,FirstDrawPolicy.MAX_PAGE_NODES))
        assertFalse(FirstDrawPolicy.withinLimit(901,FirstDrawPolicy.MAX_PAGE_NODES))
        assertFalse(FirstDrawPolicy.withinLimit(181,FirstDrawPolicy.MAX_REGION_NODES))
    }
}
