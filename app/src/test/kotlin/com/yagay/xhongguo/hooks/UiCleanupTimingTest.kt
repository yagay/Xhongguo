package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class UiCleanupTimingTest {
    @Test fun imminentFullSupersedesDirty() {
        assertEquals(150L,UiCleanupTiming.nextAt(150,80))
        assertEquals(80L,UiCleanupTiming.nextAt(500,80))
        assertEquals(80L,UiCleanupTiming.nextAt(null,80))
        assertNull(UiCleanupTiming.nextAt(null,null))
    }
    @Test fun ancestorRootSupersedesDescendants() {
        val queue=DirtyRootQueue<String>(3)
        val covers:(String,String)->Boolean={a,b->b.startsWith(a)}
        assertTrue(queue.offer("root/child",covers))
        assertTrue(queue.offer("root",covers))
        assertTrue(queue.offer("root/other",covers))
        assertEquals(listOf("root"),queue.take(4))
    }
}
