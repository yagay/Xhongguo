package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class ExtraOutputClaimsTest {
    @Test fun optionClearDoesNotReleaseNativeOutput() {
        val c=ExtraOutputClaims()
        c.finish(c.begin(ExtraOutputClaims.OPTION,true),true)
        c.finish(c.begin(ExtraOutputClaims.output(1),true),true)
        c.finish(c.begin(ExtraOutputClaims.OPTION,false),true)
        assertTrue(c.busy())
        c.finish(c.begin(ExtraOutputClaims.output(1),false),true)
        assertFalse(c.busy())
    }
    @Test fun inFlightOlderEnableBlocksEvenAfterNewerClear() {
        val c=ExtraOutputClaims();val ch=ExtraOutputClaims.output(1)
        val enable=c.begin(ch,true)
        c.finish(c.begin(ch,false),true)
        assertTrue(c.busy())
        c.finish(enable,true)
        assertTrue(c.busy())
        c.finish(c.begin(ch,false),true)
        assertFalse(c.busy())
    }
    @Test fun olderAndFailedClearsNeverAuthorizeOverlay() {
        val c=ExtraOutputClaims()
        val ch=ExtraOutputClaims.output(1)
        val old=c.begin(ch,false)
        c.finish(c.begin(ch,true),true)
        c.finish(old,true)
        assertTrue(c.busy())
        c.finish(c.begin(ch,false),false)
        assertTrue(c.busy())
        val fresh=c.begin(ch,false)
        assertTrue(c.busy())
        c.finish(fresh,true)
        assertFalse(c.busy())
    }
}
