package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class NavigationFrameDiagnosticsTest {
    @Test fun refreshAwareSamplingIsIndependentOfNavigationGate() {
        val d=NavigationFrameDiagnostics();d.start(0,120f)
        assertNull(d.sample(1_000_000L,0))
        assertNull(d.sample(10_000_000L,100))
        val r=d.sample(40_000_000L,1100)!!
        assertEquals(3,r.frames);assertEquals(30L,r.longestMs)
        assertEquals(1,r.gaps);assertEquals(1,r.missed)
        assertFalse(d.active)
    }
}
