package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class RenderAttachContractTest {
    @Test fun encodedRoleRoundTripsWithoutGuessingNames() {
        val m=NativeRenderAttachContract.Match("sc5.y","e","A","A","a0","a","I","g")
        assertEquals(m,NativeRenderAttachContract.Match.decode(m.encode()))
        assertNull(NativeRenderAttachContract.Match.decode("sc5.y|e|A"))
        assertNull(NativeRenderAttachContract.Match.decode("sc5.y|e||A|a0|a|I|g"))
    }
    @Test fun hostDependentRoleIsDeferredWithoutHostEvidence() {
        assertFalse("render-attach" in DexRoleCache.requested(emptySet(),true,false))
        assertTrue("render-attach" in DexRoleCache.requested(emptySet(),true,true))
    }
}
