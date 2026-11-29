package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.TimelineTextPosition.Box

class TimelineCompactMetricsTest {
    @Test fun feedAndSeriesHaveSameReadableSize() {
        // 115444 diagnostic: native band 31 px feed and 48 px series.
        // Representative digit ink ratio; actual device Paint is measured live.
        val d=3f;val ink=.78f
        val feed=TimelineTextMetrics.fit(36f,d,ink,31,2)!!
        val series=TimelineTextMetrics.fit(36f,d,ink,minOf(48,32),2)!!
        assertEquals(feed,series,0f)
        assertTrue(feed>=24f)
        val area=Box(18,0,1254,2641)
        val bar=Box(0,2445,1272,2476)
        val result=TimelineTextPosition.inline(area,bar,190,28,18,24,100,700,emptyList())!!
        assertTrue(bar.contains(result.placement.box))
        assertEquals("inline-right",result.placement.side)
    }
    @Test fun veryThinBandNeverOverflows() {
        assertNull(TimelineTextMetrics.fit(36f,3f,.78f,10,2))
        assertTrue(TimelineTextMetrics.fit(27f,3f,.78f,31,2)!!<=27f)
    }
    @Test fun largeFontScaleStillUsesCommonCompactCap() {
        assertEquals(30f,TimelineTextMetrics.fit(60f,3f,.75f,31,2)!!,0f)
    }
}
