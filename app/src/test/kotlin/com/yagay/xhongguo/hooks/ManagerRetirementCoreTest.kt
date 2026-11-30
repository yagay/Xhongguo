package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ManagerRetirementCoreTest {
    @Test fun nativeReleaseReentryDoesNotRepeatRelease() {
        val c=ManagerRetirementCore()
        c.request("close",true)
        assertTrue(c.begin())
        assertTrue(c.claimRelease())
        assertFalse(c.begin())
        c.request("native-release",false)
        c.end()
        assertTrue(c.begin())
        assertFalse(c.claimRelease())
        assertEquals("close",c.reason)
        c.end()
    }
    @Test fun forgetDoesNotReleaseAndRetriesAreBounded() {
        val c=ManagerRetirementCore()
        c.request("returned",false)
        assertTrue(c.begin())
        assertFalse(c.claimRelease())
        repeat(4) {
            assertTrue(c.reserveRetry())
            assertFalse(c.reserveRetry())
            c.consumeRetry()
        }
        assertFalse(c.reserveRetry())
        c.end()
    }
}
