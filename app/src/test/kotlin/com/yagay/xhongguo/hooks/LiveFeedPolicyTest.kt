package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LiveFeedPolicyTest {
    private fun filter(items: List<Any?>, selected: Int?) =
        LiveFeedPolicy.filter(items, selected) { it == "live" }
    @Test fun filtersOnlyLiveAndKeepsOrderAndOriginal() {
        val input = listOf("a", "live", null, "b", "live")
        val result = filter(input, 3)
        assertEquals(listOf("a", null, "b"), result.items)
        assertEquals(2, result.removed)
        assertEquals(2, result.selectedIndex)
        assertEquals(5, input.size)
    }
    @Test fun selectedLiveUsesNextOrPreviousNormalItem() {
        assertEquals(1, filter(listOf("a", "live", "b"), 1).selectedIndex)
        assertEquals(0, filter(listOf("a", "live"), 1).selectedIndex)
        assertNull(filter(listOf("a", "live"), null).selectedIndex)
    }
    @Test fun emptyOrAllLiveReportedWithoutFabricatingItems() {
        assertEquals(0, filter(emptyList(), null).removed)
        val result = filter(listOf("live", "live"), 0)
        assertEquals(2, result.removed)
        assertTrue(result.items.isEmpty())
    }
    @Test fun unchangedPageKeepsSameList() {
        val input = listOf("a", "b")
        assertSame(input, filter(input, 1).items)
    }
}
