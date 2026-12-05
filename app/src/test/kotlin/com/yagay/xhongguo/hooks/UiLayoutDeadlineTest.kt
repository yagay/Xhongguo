package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class UiLayoutDeadlineTest {
    @Test fun layoutHintAllowsDirtyBeforeFullButDoesNotStarve() {
        assertEquals(2600L,UiCleanupTiming.layoutDeadline(1100,1000))
        assertEquals(1180L,UiCleanupTiming.nextAt(2600,1180))
        assertEquals(2600L,UiCleanupTiming.nextAt(2600,2550))
    }
}
