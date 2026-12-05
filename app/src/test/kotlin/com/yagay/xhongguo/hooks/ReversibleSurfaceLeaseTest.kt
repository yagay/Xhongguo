package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ReversibleSurfaceLeaseTest {
    @Test fun rebindRestoresOriginalWrapperFirst() {
        val a=Any();val b=Any();val flags=mutableMapOf(a to false,b to true)
        val lease=ReversibleSurfaceLease()
        val read:(Any)->Boolean={flags.getValue(it)}
        val write:(Any,Boolean)->Unit={w,v->flags[w]=v}
        assertTrue(lease.bind(a,read,write,{true}))
        assertTrue(flags.getValue(a))
        assertTrue(lease.bind(b,read,write,{true}))
        assertFalse(flags.getValue(a))
        lease.restore(write,{true})
        assertTrue(flags.getValue(b))
        assertNull(lease.wrapper)
    }
    @Test fun partialSetterFailureStillRetainsOriginalFlag() {
        val target=Any();val lease=ReversibleSurfaceLease()
        var flag=false
        assertTrue(runCatching { lease.bind(target,{flag},{_,v->flag=v;error("native setter")},{true}) }.isFailure)
        assertTrue(flag);assertSame(target,lease.wrapper)
        lease.restore({_,v->flag=v},{true})
        assertFalse(flag);assertNull(lease.wrapper)
    }
    @Test fun failedRestoreCannotBeOverwrittenByRebind() {
        val target=Any();val next=Any();val lease=ReversibleSurfaceLease()
        lease.bind(target,{false},{_,_->},{true})
        assertTrue(runCatching { lease.bind(next,{false},{_,_->error("restore failed")},{true}) }.isFailure)
        assertSame(target,lease.wrapper)
    }
    @Test fun doesNotRestoreUnownedWrapper() {
        val a=Any();val lease=ReversibleSurfaceLease()
        lease.bind(a,{false},{_,_->},{true})
        lease.restore({_,_->fail("unowned write")},{false})
        assertNull(lease.wrapper)
    }
    @Test fun successfulNativeObservationUpdatesOnlyMatchingBaseline() {
        val lease=ReversibleSurfaceLease()
        val owner=Any();val other=Any()
        var value=false
        lease.bind(owner,{value},{_,v->value=v},{true})
        lease.updateBaseline(other,false)
        lease.updateBaseline(owner,true)
        lease.restore({_,v->value=v},{true})
        assertTrue(value)
        assertNull(lease.wrapper)
    }
}
