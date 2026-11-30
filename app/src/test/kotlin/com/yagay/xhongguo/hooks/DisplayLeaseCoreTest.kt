package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class DisplayLeaseCoreTest {
    private data class Lease(val owner:Any,val engine:Any)
    @Test fun oneDisplayAcrossBothNativeOwners() {
        val c=DisplayLeaseCore<Lease>({it.owner},{it.engine})
        val page=Any();val manager=Any();val e=Any()
        val ticket=c.reserve(page,e)!!
        assertNull(c.reserve(manager,e))
        assertTrue(c.binding(page,e))
        val first=Lease(page,e)
        assertNull(c.publish(ticket,first))
        c.finish(ticket)
        assertNull(c.reserve(manager,e))
        assertNull(c.remove(manager,e))
        assertSame(first,c.remove(page,e))
        val next=c.reserve(manager,e)!!
        assertTrue(c.binding(manager,e))
        c.finish(next)
    }
    @Test fun reservationPublishesOnlyOnce() {
        val c=DisplayLeaseCore<Lease>({it.owner},{it.engine})
        val o=Any();val e=Any();val t=c.reserve(o,e)!!;val first=Lease(o,e)
        c.publish(t,first)
        assertFalse(c.binding(o,e))
        assertTrue(runCatching { c.publish(t,Lease(o,e)) }.isFailure)
        assertSame(first,c.active)
        c.finish(t)
        assertTrue(runCatching { c.publish(t,Lease(o,e)) }.isFailure)
    }
    @Test fun replaceOnlyAfterNativeBindingAndRetainFailedRollbackCandidate() {
        val c=DisplayLeaseCore<Lease>({it.owner},{it.engine})
        val owner=Any();val e=Any()
        val first=Lease(owner,e);val a=c.reserve(owner,e)!!
        c.publish(a,first);c.finish(a)
        val b=c.reserve(owner,e)!!
        assertSame(first,c.active)
        val candidate=Lease(owner,e)
        assertSame(first,c.publish(b,candidate))
        c.finish(b)
        assertSame(candidate,c.active)
        assertNull(c.remove(owner,Any()))
        assertSame(candidate,c.remove(owner,null))
    }
}
