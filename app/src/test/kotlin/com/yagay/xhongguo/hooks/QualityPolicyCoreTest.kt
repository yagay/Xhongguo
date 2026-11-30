package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class QualityPolicyCoreTest {
    @Test fun revisionsAreAtomicAndOldChoicesAreRejected() {
        val p=QualityPolicyCore(0)
        val original=p.current()
        assertFalse(p.update(0){fail("unnecessary reset")})
        var reset=-1L
        assertTrue(p.update(1){epoch->reset=epoch;assertSame(original,p.current())})
        val highest=p.current()
        assertEquals(reset,highest.epoch)
        assertEquals(1,highest.mode)
        assertFalse(p.valid(original))
        p.update(0){}
        assertFalse(p.valid(original))
        assertFalse(p.valid(highest))
    }
}
