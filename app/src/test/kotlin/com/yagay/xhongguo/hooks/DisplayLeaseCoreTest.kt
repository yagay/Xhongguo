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
        c.publish(ticket,first)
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
    @Test fun replacementCannotReserveUntilTheEarlierHostIsRemoved() {
        val c=DisplayLeaseCore<Lease>({it.owner},{it.engine})
        val owner=Any();val e=Any()
        val first=Lease(owner,e);val a=c.reserve(owner,e)!!
        c.publish(a,first);c.finish(a)
        assertTrue(c.mayPrepare(owner))
        assertNull(c.reserve(owner,e))
        assertSame(first,c.active)
        assertSame(first,c.remove(owner,e))
        val b=c.reserve(owner,e)!!
        val candidate=Lease(owner,e)
        c.publish(b,candidate)
        c.finish(b)
        assertSame(candidate,c.active)
        assertNull(c.remove(owner,Any()))
        assertSame(candidate,c.remove(owner,null))
    }
    @Test fun oldHostCleanupCannotRemoveReplacementOnSameDecoder() {
        val core=DisplayLeaseCore<Lease>({it.owner},{it.engine})
        val owner=Any();val engine=Any()
        val first=Lease(owner,engine)
        val initial=core.reserve(owner,engine)!!
        core.publish(initial,first)
        core.finish(initial)
        assertSame(first,core.remove(owner,engine))
        val replacement=Lease(owner,engine)
        val next=core.reserve(owner,engine)!!
        core.publish(next,replacement)
        core.finish(next)
        assertNull(core.remove(owner,engine) { it===first })
        assertSame(replacement,core.remove(owner,engine) { it===replacement })
    }
}
