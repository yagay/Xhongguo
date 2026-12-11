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
    @Test fun earlyWorkHasOneRegionAndSoftBudgetWithCooldown() {
        assertEquals(1,FirstDrawPolicy.MAX_EARLY_REGIONS)
        assertTrue(FirstDrawPolicy.canStart(200,0))
        assertFalse(FirstDrawPolicy.canStart(219,100))
        assertTrue(FirstDrawPolicy.canStart(220,100))
        assertTrue(FirstDrawPolicy.withinBudget(100,102))
        assertFalse(FirstDrawPolicy.withinBudget(100,103))
    }
    @Test fun largeHierarchyIsDeferredToSettledReconciliation() {
        assertTrue(FirstDrawPolicy.withinLimit(900,FirstDrawPolicy.MAX_PAGE_NODES))
        assertFalse(FirstDrawPolicy.withinLimit(901,FirstDrawPolicy.MAX_PAGE_NODES))
        assertFalse(FirstDrawPolicy.withinLimit(181,FirstDrawPolicy.MAX_REGION_NODES))
    }
}
