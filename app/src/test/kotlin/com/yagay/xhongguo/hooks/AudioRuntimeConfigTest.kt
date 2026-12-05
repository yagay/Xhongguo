package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class AudioRuntimeConfigTest {
    @Test fun onlyPrimaryEnabledFeatureActivates() {
        fun config(master:Boolean=true,primary:Boolean=true,focus:Boolean=false,external:Boolean=true,delay:Int=0)=
            AudioRuntimeConfig.resolve(master,primary,focus,false,false,true,false,external,true,delay)
        assertTrue(config().externalEnabled)
        assertFalse(config(primary=false).enabled)
        assertFalse(config(master=false).externalEnabled)
        assertFalse(config(external=false).enabled)
        assertTrue(config(focus=true,external=false).enabled)
        assertEquals(1000L,config().externalResumeDelayMs)
        assertEquals(10000L,config(delay=99999).externalResumeDelayMs)
        assertFalse(config().disabled().externalEnabled)
    }
}
