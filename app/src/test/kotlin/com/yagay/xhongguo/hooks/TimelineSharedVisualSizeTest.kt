package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class TimelineSharedVisualSizeTest {
    @Test fun sameVisualSizeFitsBothObservedNativeBands() {
        val feed=TimelineBandGeometry.fitNativeRow(0,2439,1272,2476,24,2.9f)!!
        val series=TimelineBandGeometry.fitNativeRow(0,2443,1272,2474,24,2.9f)!!
        val shared=TimelineBandGeometry.sharedVisualSize(2.9f,31.9f,24f,2,6)
        val glyph=24f*shared.fontPx/31.9f
        assertTrue(glyph+2.9f<=minOf(feed.bottom-feed.top,series.bottom-series.top))
        assertEquals(5.8f,shared.strokePx,.001f)
        assertEquals(17.4f,shared.thumbPx,.001f)
    }
    @Test fun largeSettingsAreCappedIdenticallyNotByPage() {
        val v=TimelineBandGeometry.sharedVisualSize(3f,54f,42f,5,14)
        assertEquals(27f,v.fontPx,.001f)
        assertEquals(15f,v.strokePx,.001f)
        assertEquals(21f,v.thumbPx,.001f)
    }
    @Test fun fittingFontIsNotReduced() {
        val v=TimelineBandGeometry.sharedVisualSize(3f,27f,19f,2,6)
        assertEquals(27f,v.fontPx,.001f)
    }
}
