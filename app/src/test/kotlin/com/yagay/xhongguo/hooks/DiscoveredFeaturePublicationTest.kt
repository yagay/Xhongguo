package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DiscoveredFeaturePublicationTest {
    private fun pending(batch:DiscoveredFeaturePublication):DiscoveredFeaturePublication.Pending {
        val failure=runCatching { batch.finish() }.exceptionOrNull()
        assertTrue(failure is DiscoveredFeaturePublication.Pending)
        return failure as DiscoveredFeaturePublication.Pending
    }

    @Test fun failureDoesNotDropLaterFeaturesOrMaskRetry() {
        val calls=mutableListOf<String>()
        val batch=DiscoveredFeaturePublication { route,_ -> calls.add(route);error("diagnostic failure") }
        var secondReady=false
        batch.port("first",{false}) { error("binding failure") }
        batch.port("second",{secondReady}) { calls.add("second");secondReady=true }
        assertEquals(listOf("first","second"),calls)
        val failure=pending(batch)
        assertEquals(setOf("first"),failure.results.keys)
        assertEquals(HookPortResult.State.FAILED,failure.results.getValue("first").state)
        assertTrue(failure.registrationRetry)
    }

    @Test fun completedPublicationDoesNotRequestRetry() {
        val batch=DiscoveredFeaturePublication { _,_->error("unexpected") }
        var ready=false
        batch.port("first",{ready}) { ready=true }
        batch.finish()
        assertTrue(ready)
    }

    @Test fun installerReturningWithoutReadinessIsNotRegistrationEvidence() {
        val reported=mutableListOf<String>()
        val batch=DiscoveredFeaturePublication { route,_->reported.add(route) }
        batch.port("unknown") { Unit }
        val failure=pending(batch)
        assertTrue(reported.isEmpty()) // waiting is not an exception
        assertEquals(HookPortResult.State.EXECUTED_UNCONFIRMED,failure.results.getValue("unknown").state)
        assertTrue(failure.registrationRetry)
    }

    @Test fun missingRoleWaitsForDiscoveryRatherThanRegistrationRetry() {
        val batch=DiscoveredFeaturePublication { _,_->Unit }
        var ready=false
        batch.port("missing",{ready}) { Unit }
        val failure=pending(batch)
        assertEquals(HookPortResult.State.WAITING,failure.results.getValue("missing").state)
        assertFalse(failure.registrationRetry)
        batch.port("missing",{ready}) { ready=true }
        batch.finish()
    }
}
