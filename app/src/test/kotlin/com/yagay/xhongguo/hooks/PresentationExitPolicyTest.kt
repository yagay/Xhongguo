package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PresentationExitPolicyTest {
    @Test fun terminalEventsInterruptReturnButRepeatedPresentationDoesNot() {
        for(reason in listOf("native-stop","native-release","native-releaseAsync","activity-destroy",
            "session-replaced","new-page-session","owner-invalid","background","audio-mode"))
            assertTrue(reason,PresentationExitPolicy.interruptsReturn(reason))
        for(reason in listOf("player-visible","original-owner-resumed","expand","home-tab"))
            assertFalse(reason,PresentationExitPolicy.interruptsReturn(reason))
    }
}
