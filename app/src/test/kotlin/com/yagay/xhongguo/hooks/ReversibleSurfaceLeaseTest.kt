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
    @Test fun doesNotRestoreUnownedWrapper() {
        val a=Any();val lease=ReversibleSurfaceLease()
        lease.bind(a,{false},{_,_->},{true})
        lease.restore({_,_->fail("unowned write")},{false})
        assertNull(lease.wrapper)
    }
}
