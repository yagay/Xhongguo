package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.TimelineTextPosition.Box
class NativeTimelineInsetRegressionTest {
 @Test fun progressPercentageIsNotTrackOrigin() {
    val before=NativeTimelineInset.Track(48,48,1176f)
    val right=NativeTimelineInset.Track(48,298,926f)
    val left=NativeTimelineInset.Track(298,48,926f)
    assertTrue(NativeTimelineInset.matchesInset(1272,before,right,0,250))
    assertTrue(NativeTimelineInset.matchesInset(1272,before,left,250,0))
    assertFalse(NativeTimelineInset.matchesInset(1272,before,right.copy(length=1176f),0,250))
 }
 @Test fun textNeverExtendsOutsideThinNativeBand() {
    val area=Box(0,0,1272,2640);val bar=Box(0,2445,1272,2476)
    assertNull(TimelineTextPosition.inline(area,bar,270,48,20,12,100,700,emptyList()))
    val p=TimelineTextPosition.inline(area,bar,200,28,20,12,100,700,emptyList())!!
    assertTrue(bar.contains(p.placement.box))
 }
 @Test fun selectorStripIsNotAFreeGap() {
    val area=Box(0,0,1272,2640);val bar=Box(0,2445,1272,2476)
    val p=TimelineTextPosition.resolve(area,bar,200,28,10,35,100,listOf(Box(0,2300,1272,2445),Box(0,2476,1272,2640)))
    assertNull(p)
 }
}
