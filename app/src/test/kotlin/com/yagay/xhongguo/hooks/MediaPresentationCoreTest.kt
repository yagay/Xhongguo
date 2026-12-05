package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class MediaPresentationCoreTest {
    @Test fun staleCollectionCannotAdvanceNewVideo() {
        val p=MediaPresentationCore()
        val a=p.begin()
        assertEquals(0,a.phase)
        assertTrue(p.complete(a))
        val old=p.begin()
        assertEquals(1,old.phase)
        p.invalidate()
        assertFalse(p.complete(old))
        val next=p.begin()
        assertEquals(0,next.phase)
        assertNotEquals(old.epoch,next.epoch)
        assertTrue(p.complete(next))
        assertTrue(p.complete(p.begin()))
        assertEquals(2,p.begin().phase)
        assertTrue(p.complete(p.begin()))
        assertFalse(p.inProgress())
        assertFalse(p.complete(next))
    }
    @Test fun teardownInvalidatesAllOutstandingStages() {
        val p=MediaPresentationCore()
        val old=p.begin()
        p.reset()
        assertFalse(p.complete(old))
        assertFalse(p.inProgress())
    }
}
