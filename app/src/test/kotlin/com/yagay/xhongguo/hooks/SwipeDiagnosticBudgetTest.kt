package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SwipeDiagnosticBudgetTest {
    @Test fun samplesRoutineWorkButRetainsSlowEvidence() {
        var now=0L
        val b=SwipeDiagnosticBudget { now }
        assertTrue(b.allow("bind",1))
        now=50
        assertFalse(b.allow("bind",30))
        now=101
        assertTrue(b.allow("bind",30))
        assertTrue(b.allow("switch",1))
        now=120
        assertFalse(b.allow("bind",1))
        now=1101
        assertTrue(b.allow("bind",1))
    }
}
