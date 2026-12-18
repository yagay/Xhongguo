package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlaybackStateCoreTest {
    @Test fun firstLandscapeTouchPreservesVideoAndPausedOrPlayingState() {
        for(state in listOf(1,2)) {
            val core=PlaybackStateCore<Any,String>("page")
            val engine=Any();val portrait=Any();val landscape=Any()
            core.transfer(engine,portrait,"one","shared")
            if(state==2)core.end(engine,false)
            val first=core.current!!
            val after=core.reownVisible(first,engine,landscape,"one",state)!!.after!!
            assertSame(landscape,after.owner.get())
            assertEquals(first.generation,after.generation)
            assertEquals("shared",after.ownership)
            assertEquals(state==1,after.playing)
            assertNull(core.reownVisible(after,engine,landscape,"one",state))
        }
    }
    @Test fun landscapeCannotStealPendingOrStalePlayback() {
        val core=PlaybackStateCore<Any,String>("page")
        val engine=Any();val portrait=Any();val landscape=Any()
        core.transfer(engine,portrait,"one","page")
        val first=core.current!!
        assertNull(core.reownVisible(first,Any(),landscape,"one",1))
        assertNull(core.reownVisible(first,engine,landscape,"two",1))
        assertNull(core.reownVisible(first,engine,landscape,null,1))
        assertNull(core.reownVisible(first,engine,landscape,"one",0))
        val request=core.request(engine,portrait,"two")
        assertNull(core.reownVisible(first,engine,landscape,"one",1))
        assertTrue(core.matches(request))
        core.confirm(request,"two")
        assertNull(core.reownVisible(first,engine,landscape,"one",1))
        assertSame(portrait,core.current!!.owner.get())
    }
    @Test fun explicitLandscapeGestureHandlesMissingThenLateVideo() {
        val c=PlaybackStateCore<Any,String>("page")
        val engine=Any();val portrait=Any();val land=Any()
        c.transfer(engine,portrait,null,"page")
        val before=c.current!!
        assertNull(c.reownVisible(before,engine,land,null,1))
        assertNull(c.bindUnidentifiedGesture(before,Any(),land,null,1))
        assertNull(c.bindUnidentifiedGesture(before,engine,land,null,0))
        val next=c.request(Any(),portrait,"next")
        assertNull(c.bindUnidentifiedGesture(before,engine,land,null,1))
        assertTrue(c.matches(next))
        c.cancel(next)
        val bound=c.bindUnidentifiedGesture(before,engine,land,null,1)!!.after!!
        assertSame(land,bound.owner.get())
        assertTrue(bound.playing)
        assertNull(c.bindUnidentifiedGesture(before,engine,land,"late",1))
        val late=c.bindUnidentifiedGesture(bound,engine,land,"late",2)!!.after!!
        assertFalse(late.playing)
        assertEquals("late",late.videoId)
        assertTrue(late.generation>bound.generation)
        assertNull(c.bindUnidentifiedGesture(late,engine,portrait,"other",1))
    }
    @Test fun onlyLatestRequestMayCommit() {
        val c=PlaybackStateCore<Any,String>("page")
        val owner=Any();val a=Any();val b=Any()
        val old=c.request(a,owner,"1")
        val next=c.request(b,owner,"2")
        assertNull(c.confirm(old,"1"))
        assertNull(c.current)
        assertSame(b,c.confirm(next,"2")!!.after!!.engine.get())
        assertNull(c.confirm(next,"2"))
        assertNull(c.end(a,true))
        assertSame(b,c.current!!.engine.get())
    }
    @Test fun resumePreservesGenerationAndReusedEngineNewVideoChangesIt() {
        val c=PlaybackStateCore<Any,String>("page");val e=Any();val owner=Any()
        c.confirm(c.request(e,owner,"1"),"1")
        val first=c.current!!.generation
        c.end(e,false)
        assertFalse(c.current!!.playing)
        c.confirm(c.request(e,owner,"1"),"1")
        assertEquals(first,c.current!!.generation)
        c.confirm(c.request(e,owner,"2"),"2")
        assertNotEquals(first,c.current!!.generation)
    }
    @Test fun managerTransferAndSharedReturnPreserveOneSession() {
        val c=PlaybackStateCore<Any,String>("page");val e=Any();val owner=Any()
        c.confirm(c.request(e,owner,"1"),"1")
        val first=c.current!!.generation
        c.transfer(e,null,"1","audio")
        assertNull(c.current!!.owner.get())
        assertEquals(first,c.current!!.generation)
        val next=Any()
        c.reown(e,next,true,"shared")
        assertSame(next,c.current!!.owner.get())
        assertEquals("shared",c.current!!.ownership)
        assertEquals(first,c.current!!.generation)
        c.end(e,true)
        assertNull(c.current)
    }
    @Test fun destroyedOwnerCannotCommitPendingPlayback() {
        val c=PlaybackStateCore<Any,String>("page");val owner=Any();val e=Any()
        val r=c.request(e,owner,"1")
        c.ownerDestroyed(owner)
        assertNull(c.confirm(r,"1"))
    }
    @Test fun retiringOwnerMustMatchExactProjectedDecoder() {
        val c=PlaybackStateCore<Any,String>("page")
        val a=Any();val b=Any();val e=Any()
        c.confirm(c.request(e,a,"episode"),"episode")
        assertTrue(c.ownsForRetirement(a,e))
        assertFalse(c.ownsForRetirement(a,Any()))
        assertFalse(c.ownsForRetirement(b,e))
        c.reown(e,b,true,"shared")
        assertFalse(c.ownsForRetirement(a,e))
        assertTrue(c.ownsForRetirement(b,e))
        c.transfer(e,null,"episode","manager")
        assertFalse(c.ownsForRetirement(b,e))
    }
}
