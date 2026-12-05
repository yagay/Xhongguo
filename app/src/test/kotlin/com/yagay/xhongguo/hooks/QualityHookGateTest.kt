package com.yagay.xhongguo.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityHookGateTest {
    @Test fun aRetryArmsTheObserverRegisteredDuringTheFirstAttempt() {
        val gate=QualityHookGate<String>()
        assertTrue(gate.claim("same-contract"))
        val firstObserver={ gate.ready("same-contract") }

        assertFalse(gate.publish("same-contract",false))
        assertFalse(firstObserver())
        assertTrue(gate.claim("same-contract"))
        assertTrue(gate.publish("same-contract",true))
        assertTrue(firstObserver())
    }

    @Test fun anotherPhysicalContractCannotActivatePartiallyInstalledObservers() {
        val gate=QualityHookGate<String>()
        assertTrue(gate.claim("original"))
        assertFalse(gate.claim("different"))
        assertFalse(gate.publish("different",true))
        assertFalse(gate.ready("original"))
    }
}
