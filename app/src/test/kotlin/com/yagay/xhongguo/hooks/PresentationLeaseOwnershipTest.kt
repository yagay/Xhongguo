package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PresentationLeaseOwnershipTest {
    @Test fun onlyTheSameOwnerCanReplaceAnExistingDisplay() {
        val first=String(charArrayOf('a'))
        val other=String(charArrayOf('a'))
        assertEquals(first,other)
        assertTrue(VideoPresentationCoordinator.canReplace(null,first))
        assertTrue(VideoPresentationCoordinator.canReplace(first,first))
        assertFalse(VideoPresentationCoordinator.canReplace(first,other))
    }
    @Test fun modeSnapshotIsExclusiveAndMasterGated() {
        val mini=PlaybackRuntimeConfig(true,PlaybackRuntimeConfig.Mode.MINI,true)
        assertTrue(mini.videoMini)
        assertTrue(mini.continuity)
        assertTrue(mini.background)
        assertFalse(mini.audioBar)
        val disabled=mini.copy(master=false)
        assertFalse(disabled.videoMini)
        assertFalse(disabled.background)
        assertFalse(disabled.continuity)
    }
}
