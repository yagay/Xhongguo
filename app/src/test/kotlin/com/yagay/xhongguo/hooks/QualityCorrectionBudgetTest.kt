package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class QualityCorrectionBudgetTest {
    @Test fun atMostTwoRequestsAndCooldown() {
        val budget=QualityCorrectionBudget()
        assertEquals(QualityCorrectionBudget.Decision.REQUEST,budget.next(100))
        assertEquals(QualityCorrectionBudget.Decision.WAIT,budget.next(600))
        assertEquals(1000L,budget.waitMs(600))
        assertEquals(QualityCorrectionBudget.Decision.REQUEST,budget.next(1600))
        assertEquals(QualityCorrectionBudget.Decision.EXHAUSTED,budget.next(3100))
        assertTrue(budget.exhausted())
        assertEquals(2,budget.attempts)
    }
    @Test fun freshGenerationHasIndependentBudget() {
        val a=QualityCorrectionBudget()
        a.next(100);a.next(1600)
        val b=QualityCorrectionBudget()
        assertEquals(QualityCorrectionBudget.Decision.REQUEST,b.next(1600))
        assertEquals(1,b.attempts)
    }
}
