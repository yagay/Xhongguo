package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames
import org.junit.Assert.*
import org.junit.Test

class VerifiedVersionDisplayTest {
    @Test fun onlyAuditedDomesticVersionIsPresentedAsVerified() {
        assertEquals(listOf(TargetNames.CN_PACKAGE), VerifiedVersionDisplay.clients.map { it.second })
        assertEquals(listOf("7.4.2.32"), VerifiedVersionDisplay.versions)
        assertTrue(VerifiedVersionDisplay.state("7.3.1.32").startsWith("未列入"))
        assertTrue(VerifiedVersionDisplay.state(null).startsWith("未列入"))
        assertTrue(VerifiedVersionDisplay.state("7.4.2.32").contains("功能逐项验证"))
        assertTrue(TargetNames.OVERSEA_PACKAGE != TargetNames.CN_PACKAGE)
        assertTrue(TargetNames.SUPPORTED_OVERSEA_VERSIONS.isNotEmpty())
    }
}
