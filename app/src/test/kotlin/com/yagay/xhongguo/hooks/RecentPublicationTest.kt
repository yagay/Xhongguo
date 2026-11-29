package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class RecentPublicationTest {
    @Test fun suppressOnlyRecentlyPublishedIdenticalContent() {
        val p=RecentPublication<String>(1200)
        assertFalse(p.matches("a",100))
        p.published("a",100)
        assertTrue(p.matches("a",1299))
        assertFalse(p.matches("a",1300))
        assertFalse(p.matches("b",101))
        p.clear()
        assertFalse(p.matches("a",101))
    }
}
