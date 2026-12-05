package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlaybackStateCoreTest {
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
