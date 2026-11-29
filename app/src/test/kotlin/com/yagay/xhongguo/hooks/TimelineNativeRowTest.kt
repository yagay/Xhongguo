package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class TimelineNativeRowTest {
    @Test fun requestedHeightDoesNotExpandObservedFeedOrSeries() {
        val feed=TimelineBandGeometry.fitNativeRow(0,2439,1272,2476,24,2.9f)!!
        val series=TimelineBandGeometry.fitNativeRow(0,2443,1272,2474,36,2.9f)!!
        assertEquals(2439,feed.top);assertEquals(2476,feed.bottom)
        assertEquals(2443,series.top);assertEquals(2474,series.bottom)
    }
    @Test fun occupiedAreaCannotBeUsed() {
        assertNull(TimelineBandGeometry.fitNativeRow(0,2468,1272,2476,24,2.9f))
        assertNull(TimelineBandGeometry.fitNativeRow(0,2476,1272,2476,24,2.9f))
    }
    @Test fun smallerHeightStaysInOriginalBand() {
        val row=TimelineBandGeometry.fitNativeRow(0,2400,1272,2476,18,2.9f)!!
        assertEquals(2424,row.top);assertEquals(2476,row.bottom)
    }
}
