package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PauseControlRestoreCoreTest {
    @Test fun nestedRevealSupersedesRestoreAndRetainsOriginalBaseline() {
        val core=PauseControlRestoreCore<Any,Int>()
        val view=Any()
        val first=core.reveal(view) { 4 }
        val replacement=core.reveal(view) { error("baseline already captured") }

        assertFalse(core.valid(view,first))
        assertFalse(core.complete(view,first))
        assertEquals(4,replacement.baseline)
        assertTrue(core.complete(view,replacement))
        assertTrue(core.snapshot().isEmpty())
    }

    @Test fun differentViewsRestoreIndependently() {
        val core=PauseControlRestoreCore<Any,Int>()
        val first=Any();val second=Any()
        val a=core.reveal(first) { 4 }
        val b=core.reveal(second) { 8 }

        assertFalse(core.complete(second,a))
        assertTrue(core.complete(first,a))
        assertTrue(core.valid(second,b))
    }
}
