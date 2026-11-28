package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PresentationEpochTest {
    @Test fun returnedPageRejectsDelayedMount() {
        val gate = PresentationEpoch()
        val first = gate.next()
        assertTrue(gate.valid(first))
        gate.invalidate()
        assertFalse(gate.valid(first))
        val second = gate.next()
        assertTrue(gate.valid(second))
        assertFalse(gate.valid(first))
    }
    @Test fun newerMountRejectsOldVerification() {
        val gate = PresentationEpoch()
        val old = gate.next()
        val current = gate.next()
        assertFalse(gate.valid(old))
        assertTrue(gate.valid(current))
    }
}
