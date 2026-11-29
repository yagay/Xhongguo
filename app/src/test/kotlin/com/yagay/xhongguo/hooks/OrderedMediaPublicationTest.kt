package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class OrderedMediaPublicationTest {
    @Test fun latestPerFieldInPublicationOrder() {
        val queue=OrderedLatestWork<LatestMediaPublication.Slot,String>(LatestMediaPublication.Slot.entries)
        queue.put(LatestMediaPublication.Slot.NOTIFICATION,"card")
        queue.put(LatestMediaPublication.Slot.METADATA,"old")
        queue.put(LatestMediaPublication.Slot.STATE,"state")
        queue.put(LatestMediaPublication.Slot.METADATA,"new")
        assertEquals(listOf("new","state","card"),queue.take())
        assertTrue(queue.take().isEmpty())
    }
    @Test fun actionKindPreservesTerminalAndPauseSemantics() {
        assertEquals(PlaybackEventKind.PLAY,PlaybackEventKind.from("start"))
        assertTrue(PlaybackEventKind.from("releaseAsync").terminal)
        assertFalse(PlaybackEventKind.from("pause").terminal)
    }
}
