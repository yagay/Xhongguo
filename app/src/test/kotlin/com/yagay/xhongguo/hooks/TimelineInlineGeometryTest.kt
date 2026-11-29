package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class TimelineInlineGeometryTest {
    @Test fun rowFitsObservedFeedAndSeries() {
        val feed=TimelineBandGeometry.inlineBand(0,1272,2476,0,2439,1272,2476,2.9f)!!
        val series=TimelineBandGeometry.inlineBand(0,1272,2474,0,2443,1272,2503,2.9f)!!
        assertEquals(2439,feed.top)
        assertEquals(2476,feed.bottom)
        assertEquals(2443,series.top)
        assertEquals(2474,series.bottom)
        assertTrue(series.bottom<2493)
    }
    @Test fun labelsReserveIndependentSpace() {
        val layout=TimelineBandGeometry.inlineLayout(32,1240,94f,2.9f)!!
        assertTrue(layout.lineLeft>=144)
        assertTrue(layout.lineRight<=1128)
        assertNull(TimelineBandGeometry.inlineLayout(0,100,94f,2.9f))
    }
}
