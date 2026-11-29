package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class DirectTimelineBandTest {
    private fun b(t:Int,bot:Int)=TimelineBandGeometry.Band(0,t,1272,bot)
    @Test fun latestSdkBandUsesCenterNotBottom() {
        val home=b(2445,2476)
        assertEquals(b(2445,2469),TimelineBandGeometry.directBand(home,24,2460,listOf(b(2469,2490))))
        val series=b(2449,2497)
        assertEquals(b(2459,2483),TimelineBandGeometry.directBand(series,24,2471,listOf(b(2483,2510))))
    }
    @Test fun keepValidRowDuringLayoutChanges() {
        val row=b(2451,2475)
        assertEquals(row,TimelineBandGeometry.directBand(b(2449,2497),24,2475,emptyList(),row))
        assertNull(TimelineBandGeometry.directBand(b(2445,2476),24,2460,listOf(b(2455,2465))))
    }
    @Test fun obstaclesOutsideTheTrackDoNotBlock() {
        val row=b(2448,2472)
        assertEquals(row,TimelineBandGeometry.directBand(b(2445,2476),24,2460,listOf(TimelineBandGeometry.Band(1300,2445,1400,2476))))
    }
}
