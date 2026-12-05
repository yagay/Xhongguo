package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureAvailabilityPolicy.State
import org.junit.Assert.*
import org.junit.Test

class RuntimePresentationEvidenceTest {
    @Test fun modernRegistrationsAreReportedAsPartial() {
        val routes=setOf("unified-native-host-modern","continuity-dynamic-wrapper-pause")
        val evidence=RuntimeCapabilities.presentationEvidence { if(it in routes)1 else 0 }
        assertEquals(State.PARTIAL,evidence.getValue("in_app_mini_player").state)
        assertEquals(State.PARTIAL,evidence.getValue("in_app_continuous_playback").state)
    }

    @Test fun observationAloneDoesNotMarkEitherFeatureAvailable() {
        val evidence=RuntimeCapabilities.presentationEvidence { if(it=="dynamic-normal-host-observe")1 else 0 }
        assertTrue(evidence.values.all { it.state==State.UNKNOWN })
    }
}
