package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.ExtraOutputClaims.Kind

class ExtraOutputClaimsTest {
    @Test fun optionClearDoesNotReleaseNativeOutput() {
        val c=ExtraOutputClaims();val surface=Any()
        c.finish(c.begin(Kind.OPTION,enable=true),true)
        c.finish(c.begin(Kind.ADD,surface),true)
        c.finish(c.begin(Kind.OPTION,enable=false),true)
        assertTrue(c.busy())
        c.finish(c.begin(Kind.REMOVE,surface),true)
        assertFalse(c.busy())
    }
    @Test fun operationTargetsPhysicalSurfaceNotEquals() {
        val c=ExtraOutputClaims();val a=String(charArrayOf('x'));val b=String(charArrayOf('x'))
        c.finish(c.begin(Kind.ADD,a),true)
        c.finish(c.begin(Kind.ADD,b),true)
        c.finish(c.begin(Kind.REMOVE,a),true)
        assertTrue(c.busy())
        c.finish(c.begin(Kind.REMOVE,b),true)
        assertFalse(c.busy())
    }
    @Test fun staleCompletionDoesNotAuthorizeRetirement() {
        val c=ExtraOutputClaims();val surface=Any()
        val old=c.begin(Kind.REMOVE,surface)
        assertTrue(c.inFlight())
        assertTrue(c.finish(c.begin(Kind.ADD,surface),true))
        assertFalse(c.finish(old,true))
        assertFalse(c.inFlight())
        assertTrue(c.busy())
    }
    @Test fun overlappingAndFailedCommandsRequireSettledClearAll() {
        val c=ExtraOutputClaims();val surface=Any()
        val add=c.begin(Kind.ADD,surface)
        c.finish(c.begin(Kind.REMOVE,surface),true)
        assertTrue(c.busy())
        c.finish(add,true)
        assertTrue(c.busy())
        c.finish(c.begin(Kind.CLEAR_ALL),false)
        assertTrue(c.busy())
        c.finish(c.begin(Kind.CLEAR_ALL),true)
        assertFalse(c.busy())
    }
}
