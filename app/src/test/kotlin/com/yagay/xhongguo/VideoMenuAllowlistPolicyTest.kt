package com.yagay.xhongguo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMenuAllowlistPolicyTest {
    @Test fun existingSelectionStillUsesMasterSwitch() {
        val chosen=VideoMenuPolicy.key("SPEED")
        assertTrue(VideoMenuPolicy.selected { it==VideoMenuPolicy.MASTER || it==chosen }.contains("SPEED"))
        assertTrue(VideoMenuPolicy.selected { it==chosen }.isEmpty())
    }

    @Test fun legacyHideDoesNotRemoveUnknownEntries() {
        assertTrue(VideoMenuPolicy.hide("SPEED",setOf("SPEED")))
        assertFalse(VideoMenuPolicy.hide("FUTURE_OFFICIAL_ITEM",setOf("SPEED")))
        assertFalse(VideoMenuPolicy.hide(null,setOf("SPEED")))
    }

    @Test fun allowlistHasIndependentPersistedKey() {
        assertFalse(VideoMenuPolicy.ALLOWLIST in VideoMenuPolicy.keys)
        assertFalse(VideoMenuPolicy.ALLOWLIST==VideoMenuPolicy.MASTER)
    }
}
