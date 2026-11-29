package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class RuntimeWorkSchedulerTest {
    @Test fun latestPayloadKeepsEarliestDeadline() {
        val q=CoalescedWorkQueue<String,String>()
        q.put("ui",100,"old")
        q.put("ui",200,"new")
        assertNull(q.takeReady(99))
        assertEquals("new",q.takeReady(100))
        assertNull(q.nextAt())
    }
    @Test fun routesAreIndependentAndCancellationRemovesPendingWork() {
        val q=CoalescedWorkQueue<String,String>()
        q.put("ui",100,"ui")
        q.put("media",50,"media")
        q.put("mine",30,"mine")
        q.cancel("mine")
        assertEquals(50L,q.nextAt()!!)
        assertEquals("media",q.takeReady(100))
        assertEquals("ui",q.takeReady(100))
        assertNull(q.takeReady(100))
    }
    @Test fun indexedWalkKeepsIndependentMasksAndSkipsNullChildren() {
        val seen=linkedMapOf<String,Int>()
        val both=LegacyUiRules.QUICK or LegacyUiRules.PROGRESS
        LegacyUiRules.walkIndexed("root",both,{ if(it=="root")2 else 0 },
            { _,index->if(index==1)"child" else null }) { node,mask->
            seen[node]=mask
            if(node=="root")LegacyUiRules.QUICK else mask
        }
        assertEquals(both,seen["root"])
        assertEquals(LegacyUiRules.PROGRESS,seen["child"])
    }
    @Test fun timelineFormattingKeepsExistingOutput() {
        assertEquals("00:00",PlaybackTimelineProvider.format(-1))
        assertEquals("01:05",PlaybackTimelineProvider.format(65000))
        assertEquals("1:01:05",PlaybackTimelineProvider.format(3665000))
    }
}
