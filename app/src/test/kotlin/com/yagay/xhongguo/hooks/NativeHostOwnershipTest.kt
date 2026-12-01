package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeHostOwnershipTest {
    private fun known(value:Any?)=NativeHostRead.Observation.Known(value)
    @Test fun absentEvidenceNeverAuthorizesDetach() {
        val host=Any()
        val unknown=NativeHostRead.Observation.Unknown
        assertEquals(NativeHostOwnership.State.UNKNOWN,NativeHostOwnership.state(unknown,host,{known(null)}){false})
        assertEquals(NativeHostOwnership.State.UNKNOWN,NativeHostOwnership.state(known(host),host,{unknown}){false})
        assertEquals(NativeHostOwnership.State.UNKNOWN,NativeHostOwnership.state(known(host),host,{known(null)}){false})
        assertEquals(NativeHostOwnership.State.UNKNOWN,NativeHostOwnership.state(known(host),host,{known(Any())}){null})
    }
    @Test fun onlyPhysicalHostReplacementOrConfirmedReleaseAuthorizesDetach() {
        val host=Any();val engine=Any()
        assertEquals(NativeHostOwnership.State.DETACHED,NativeHostOwnership.state(known(null),host,{known(engine)}){false})
        assertEquals(NativeHostOwnership.State.DETACHED,NativeHostOwnership.state(known(Any()),host,{known(engine)}){false})
        assertEquals(NativeHostOwnership.State.HELD,NativeHostOwnership.state(known(host),host,{known(engine)}){false})
        assertEquals(NativeHostOwnership.State.DETACHED,NativeHostOwnership.state(known(host),host,{known(engine)}){true})
    }
}
