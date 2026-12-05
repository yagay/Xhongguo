package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class MediaProjectionIdentityTest {
    @Test fun separatesVideoTransitionFromSameSessionResume() {
        assertTrue(MediaProjectionIdentity.changed(true,"a","a",1,1))
        assertTrue(MediaProjectionIdentity.changed(false,"a","b",1,1))
        assertTrue(MediaProjectionIdentity.changed(false,null,null,1,2))
        assertFalse(MediaProjectionIdentity.changed(false,"a","a",1,1))
        assertFalse(MediaProjectionIdentity.changed(false,"a",null,-1,-1))
        assertFalse(MediaProjectionIdentity.changed(false,null,"a",-1,-1))
    }
    @Test fun playbackStateDoesNotLeakAcrossGenerations() {
        val p=MediaEngineProjection();val engine=Any()
        p.commit(engine,"one",1)
        assertTrue(p.setPlaying(true));assertTrue(p.playing())
        p.commit(engine,null,1);assertTrue(p.playing())
        p.commit(engine,"two",2);assertFalse(p.playing())
        assertTrue(p.setPlaying(true));assertTrue(p.clear())
        assertFalse(p.playing());assertNull(p.get())
    }
    @org.junit.Test fun engineProjectionRetiresAndTracksGeneration() {
        val p=MediaEngineProjection(); val engine=Any(); val next=Any()
        org.junit.Assert.assertTrue(p.changed(engine,"one",1))
        p.commit(engine,"one",1)
        org.junit.Assert.assertSame(engine,p.get())
        org.junit.Assert.assertFalse(p.changed(engine,null,1))
        p.commit(engine,null,1)
        org.junit.Assert.assertTrue(p.changed(engine,"two",1))
        org.junit.Assert.assertTrue(p.changed(engine,"one",2))
        p.commit(next,"two",2)
        org.junit.Assert.assertSame(next,p.get())
        p.clear()
        org.junit.Assert.assertNull(p.get())
    }
}
