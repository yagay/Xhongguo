package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class DisplayCadenceTest {
    @Test fun onlyRecurringWorkIsAlignedWithinBound() {
        assertEquals(100L,DisplayCadence.delay(27,100))
        assertEquals(750L,DisplayCadence.delay(250,750))
        assertEquals(848L,DisplayCadence.delay(27,750))
    }
}
