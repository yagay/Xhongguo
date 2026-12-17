package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import org.junit.Assert.*
import org.junit.Test

class FeedDeliveryTest {
    @Test fun mergePendingAndBoundRequests() {
        val budget=FeedRefillBudget()
        repeat(3) {
            val token=requireNotNull(budget.reserve())
            assertNull(budget.reserve())
            assertTrue(budget.begin(token))
            assertFalse(budget.begin(token))
        }
        assertNull(budget.reserve())
        budget.reset()
        val stale=requireNotNull(budget.reserve())
        budget.reset()
        val fresh=requireNotNull(budget.reserve())
        assertFalse(budget.begin(stale))
        assertTrue(budget.begin(fresh))
    }
    @Test fun filteredEmptyBatchIsNotConfusedWithNaturalEnd() {
        val empty=emptyList<Any>()
        val reasons=setOf(Category.MINI_GAME)
        val output=FeedDelivery.rememberEmpty(empty,reasons) as List<*>
        assertNotSame(empty,output)
        assertTrue(FeedDelivery.consume(empty).isEmpty())
        assertEquals(reasons,FeedDelivery.consume(output))
        assertTrue(FeedDelivery.consume(output).isEmpty())
    }
}
