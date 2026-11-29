package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class TimelineBandGeometryTest {
    @Test fun observedFeedAndSeriesStayAboveVideoEdge() {
        val feed=TimelineBandGeometry.resolve(0,1272,2476,0,2439,1272,2476,2.9f)!!
        val series=TimelineBandGeometry.resolve(0,1272,2474,0,2443,1272,2503,2.9f)!!
        assertEquals(2439,feed.top)
        assertEquals(2465,feed.bottom)
        assertEquals(2443,series.top)
        assertEquals(2463,series.bottom)
        assertTrue(series.bottom<2493)
    }
    @Test fun rejectsEpisodeToolbarAndWholePlayer() {
        assertNull(TimelineBandGeometry.resolve(0,1272,2474,47,2493,1225,2623,2.9f))
        assertNull(TimelineBandGeometry.resolve(0,1272,2474,0,0,1272,2641,2.9f))
    }
}
