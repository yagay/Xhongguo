package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ManagerHostLeaseCoreTest {
    @Test fun replacementCannotReuseOldBaselineOrDetachLiveHost() {
        val w=Any();val e=Any();val hidden=Any();val mini=Any();val next=Any()
        val c=ManagerHostLeaseCore<Any,Any>(w,e)
        assertTrue(c.observe(w,e,hidden,false,false).usable)
        assertTrue(c.capture(w,e,hidden,Any()))
        val old=c.owner
        assertTrue(c.mount(old,mini))
        val change=c.observe(w,next,mini,true,true)
        assertFalse(change.usable);assertNull(change.detached);assertNull(c.baseline)
        assertFalse(c.mount(old,mini));assertSame(mini,c.visible?.host)
        val newHidden=Any()
        val settled=c.observe(w,next,newHidden,false,false)
        assertTrue(settled.usable);assertSame(old,settled.detached?.owner)
        assertTrue(c.capture(w,next,newHidden,Any()))
    }
    @Test fun reentrantObservationDoesNotEraseNativeCandidate() {
        val w=Any();val e=Any();val hidden=Any();val mini=Any();val next=Any()
        val c=ManagerHostLeaseCore<Any,Any>(w,e)
        c.observe(w,e,hidden,false,false);c.capture(w,e,hidden,Any())
        val owner=c.owner;val ticket=c.reserve(owner,mini)!!
        assertFalse(c.observe(w,e,mini,true,true).usable)
        assertNotNull(c.baseline)
        assertFalse(c.observe(w,next,mini,true,true).usable)
        assertNull(c.baseline)
        assertFalse(c.settle(ticket,true))
        assertSame(mini,c.visible?.host);assertSame(owner,c.visible?.owner)
        assertFalse(c.mountPending())
        assertFalse(c.settle(ticket,false))
    }
    @Test fun sameOwnerCanRestoreAndReattachWithoutNewBaseline() {
        val w=Any();val e=Any();val hidden=Any();val mini=Any();val snapshot=Any()
        val c=ManagerHostLeaseCore<Any,Any>(w,e)
        c.observe(w,e,hidden,false,false);c.capture(w,e,hidden,snapshot)
        assertTrue(c.mount(c.owner,mini))
        assertTrue(c.observe(w,e,mini,true,true).usable)
        assertSame(snapshot,c.baseline?.snapshot)
        assertTrue(c.clearVisible(c.visible!!))
        assertTrue(c.observe(w,e,hidden,false,false).usable)
        assertSame(snapshot,c.baseline?.snapshot)
    }
}
