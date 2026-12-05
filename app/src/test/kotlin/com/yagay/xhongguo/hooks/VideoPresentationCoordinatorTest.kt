package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class VideoPresentationCoordinatorTest {
    @Test fun sharedReturnDoesNotPreserveDismissalWhenExplicitlyReset() {
        val c=VideoPresentationCoordinator.Cycle()
        c.dismiss();c.beginReturn();assertTrue(c.returning)
        c.completeReturn(failed=false,resetDismissal=true)
        assertFalse(c.userDismissed)
        assertEquals(VideoPresentationCoordinator.State.NORMAL,c.state)
        c.beginReturn();c.completeReturn(failed=true)
        assertEquals(VideoPresentationCoordinator.State.FAILED,c.state)
    }
    @Test fun repeatTwentyCycles() {
        val c=VideoPresentationCoordinator.Cycle()
        repeat(20) {
            c.leaveNormal()
            assertTrue(c.requestMini())
            c.mounted()
            assertEquals(VideoPresentationCoordinator.State.MINI,c.state)
            c.requestNormal()
            c.beginRestore()
            assertFalse(c.finishRestore(true))
            assertEquals(VideoPresentationCoordinator.State.NORMAL,c.state)
        }
    }
    @Test fun keepLatestRequestDuringRestore() {
        val c=VideoPresentationCoordinator.Cycle()
        c.leaveNormal(); c.requestMini(); c.mounted()
        c.requestNormal(); c.beginRestore()
        c.leaveNormal()
        assertFalse(c.requestMini())
        assertTrue(c.finishRestore(true))
        assertTrue(c.requestMini())
    }
    @Test fun failedRestoreCannotReplayMiniOrAcceptLateMount() {
        val c=VideoPresentationCoordinator.Cycle()
        c.requestMini();c.mounted();c.requestNormal();c.beginRestore();c.leaveNormal()
        assertFalse(c.finishRestore(false));c.mounted()
        assertEquals(VideoPresentationCoordinator.State.FAILED,c.state)
        c.leaveNormal();assertTrue(c.requestMini());c.mounted()
        assertEquals(VideoPresentationCoordinator.State.MINI,c.state)
    }
    @Test fun cancellationDoesNotRetireCommittedMini() {
        val c=VideoPresentationCoordinator.Cycle()
        c.requestMini();c.cancelUncommitted();c.mounted()
        assertEquals(VideoPresentationCoordinator.State.NORMAL,c.state)
        c.requestMini();c.mounted();c.cancelUncommitted()
        assertEquals(VideoPresentationCoordinator.State.MINI,c.state)
    }
    @Test fun dismissalAndFailureAreSeparate() {
        val c=VideoPresentationCoordinator.Cycle()
        c.leaveNormal(); c.requestMini(); c.mounted(); c.dismiss()
        assertFalse(c.requestMini())
        c.normal(); c.leaveNormal(); assertTrue(c.requestMini())
        c.fail(); assertFalse(c.requestMini())
        c.normal(); c.leaveNormal(); assertTrue(c.requestMini())
    }
    @Test fun oldMiniGeometryCannotPassFullSizeCheck() {
        assertFalse(RendererGeometry.matches(369,656,1272,2474))
        assertTrue(RendererGeometry.matches(1272,2474,1272,2474))
        assertTrue(RendererGeometry.matches(1272,716,1272,716))
    }
}
