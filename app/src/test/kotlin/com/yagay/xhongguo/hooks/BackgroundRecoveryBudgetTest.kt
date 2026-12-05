package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class BackgroundRecoveryBudgetTest {
    @Test fun delayedRecoveryAndLateBackgroundConfirmationShareOneAttempt() {
        val budget=BackgroundRecoveryBudget()
        budget.start(1000,false)
        assertTrue(budget.spend(1250))
        assertFalse(budget.promote(1300))
        assertFalse(budget.spend(1500))
    }

    @Test fun immediateRecoveryCannotBeFollowedByAnotherPlay() {
        val budget=BackgroundRecoveryBudget()
        budget.start(1000,false)
        assertTrue(budget.promote(1100))
        assertEquals(601100L,budget.protectUntil)
        assertFalse(budget.spend(1200))
        budget.retire()
        assertEquals(0L,budget.protectUntil)
        assertFalse(budget.spend(1300))
    }

    @Test fun expiredBackgroundRequestCannotBePromoted() {
        val budget=BackgroundRecoveryBudget()
        budget.start(1000,false)
        assertFalse(budget.promote(5001))
        assertEquals(0L,budget.protectUntil)
    }
}
