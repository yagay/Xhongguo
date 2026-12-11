package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames
import org.junit.Assert.*
import org.junit.Test

class VerifiedVersionDisplayTest {
    @Test fun stableReferencesDoNotClaimDeviceSupport() {
        assertEquals(listOf(TargetNames.CN_PACKAGE), VerifiedVersionDisplay.clients.map { it.second })
        assertEquals(listOf("7.3.7.32", "7.4.7.32"), VerifiedVersionDisplay.versions)
        assertTrue(VerifiedVersionDisplay.state("7.4.2.32").startsWith("已识别"))
        assertTrue(VerifiedVersionDisplay.state(null).startsWith("未识别"))
        assertFalse(VerifiedVersionDisplay.state("7.4.7.67").contains("正式版对照基准"))
        for(v in VerifiedVersionDisplay.versions)
            assertTrue(VerifiedVersionDisplay.state(v).contains("正式版对照基准"))
    }
}
