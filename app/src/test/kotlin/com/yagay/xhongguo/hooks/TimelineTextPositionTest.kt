package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.TimelineTextPosition.Box
class TimelineTextPositionTest {
 @Test fun rightBlockedMovesHorizontally() {
   val area=Box(0,0,400,800);val track=Box(0,700,400,710)
   val p=TimelineTextPosition.resolve(area,track,100,20,5,30,100,listOf(Box(300,670,400,700)))!!
   assertEquals(Box(200,675,300,695),p.box)
 }
 @Test fun landscapeDoesNotUsePortraitYThreshold() {
   val area=Box(20,0,1000,450);val track=Box(20,120,1000,132)
   val p=TimelineTextPosition.resolve(area,track,130,24,5,30,50,emptyList())!!
   assertEquals(Box(445,91,575,115),p.box)
 }
 @Test fun inlineMovesToOtherEndAndNeverShrinksBelowMinimum() {
   val area=Box(0,0,400,800);val track=Box(0,700,400,720)
   val p=TimelineTextPosition.inline(area,track,90,20,10,5,100,220,listOf(Box(300,690,400,730)))!!
   assertEquals("inline-left",p.placement.side);assertEquals(105,p.left);assertEquals(0,p.right)
   assertNull(TimelineTextPosition.inline(area,track,220,20,10,5,100,220,emptyList()))
 }
 @Test fun noOverlapAndSafeFallback() {
   val area=Box(0,0,400,800);val track=Box(0,700,400,710)
   val p=TimelineTextPosition.resolve(area,track,100,20,5,30,100,listOf(Box(0,640,400,700)))!!
   assertEquals("below",p.side)
   assertFalse(p.box.overlaps(track))
 }
}
