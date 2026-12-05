package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class VisibilityLedgerTest {
    private fun ledger()=VisibilityLedger<Any>(0){desired,claims->
        if(desired!=0)desired else if(8 in claims)8 else if(4 in claims)4 else 0
    }
    @Test fun independentOwnersAndNativeRequestSurviveRestoration() {
        val l=ledger();val view=Any()
        assertEquals(8,l.claim(view,"controls",8,0))
        assertEquals(8,l.claim(view,"mask",4,8))
        assertEquals(0,l.desired(view))
        assertEquals(8,l.hostRequested(view,0))
        assertEquals(4,l.release(view,"controls",8)!!.restore)
        assertFalse(l.owns(view,"controls"))
        assertTrue(l.owns(view,"mask"))
        assertEquals(0,l.release(view,"mask",4)!!.restore)
        assertFalse(l.owns(view))
    }
    @Test fun failedSetterRetainsOwnerAndBaselineUntilRetry() {
        val l=ledger();val v=Any()
        l.claim(v,"a",8,0)
        assertNull(l.release(v,"a",8){false})
        assertTrue(l.owns(v,"a"))
        assertEquals(listOf(v),l.snapshot("a"))
        assertEquals(0,l.desired(v))
        assertEquals(0,l.release(v,"a",8){true}!!.restore)
        assertFalse(l.owns(v))
    }
    @Test fun reentrantClaimInvalidatesPreparedRelease() {
        val l=ledger();val v=Any()
        l.claim(v,"a",8,0)
        assertNull(l.release(v,"a",8) {
            l.claim(v,"a",8,8)
            true
        })
        assertTrue(l.owns(v,"a"))
        assertEquals(0,l.desired(v))
        assertEquals(0,l.release(v,"a",8)!!.restore)
    }
    @Test fun nativeHiddenBaselineAndReboundViewAreNotOverwritten() {
        val l=ledger();val v=Any()
        l.claim(v,"a",8,0)
        assertEquals(4,l.hostRequested(v,4))
        assertEquals(4,l.release(v,"a",4)!!.restore)
        l.claim(v,"a",8,4)
        assertNull(l.release(v,"a",0)!!.restore)
    }
}
