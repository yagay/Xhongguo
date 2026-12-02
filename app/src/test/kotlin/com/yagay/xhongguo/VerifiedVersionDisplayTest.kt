package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames
import org.junit.Assert.*
import org.junit.Test

class VerifiedVersionDisplayTest {
    @Test fun onlyCurrentDomesticVersionIsPresentedAsTheValidationTarget() {
        assertEquals(listOf(TargetNames.CN_PACKAGE), VerifiedVersionDisplay.clients.map { it.second })
        assertEquals(listOf("7.4.7.67"), VerifiedVersionDisplay.versions)
        assertTrue(VerifiedVersionDisplay.state("7.4.2.32").startsWith("当前适配范围外"))
        assertTrue(VerifiedVersionDisplay.state(null).startsWith("当前适配范围外"))
        assertTrue(VerifiedVersionDisplay.state("7.4.7.67").contains("源码参考版本"))
        assertEquals("7.4.7.32",VerifiedVersionDisplay.summary)
        assertEquals("推荐正式版",VerifiedVersionDisplay.title)
        assertTrue(VerifiedVersionDisplay.state("7.4.7.32").contains("待逐项验证"))
        assertFalse(TargetNames.isSupported(TargetNames.CN_PACKAGE,"7.4.7.32"))
        assertTrue(TargetNames.OVERSEA_PACKAGE != TargetNames.CN_PACKAGE)
        assertTrue(TargetNames.SUPPORTED_OVERSEA_VERSIONS.isEmpty())
        assertEquals(VerifiedVersionDisplay.versions, TargetNames.SUPPORTED_CN_VERSIONS)
        assertTrue(TargetNames.isSupported(TargetNames.CN_PACKAGE, "7.4.7.67"))
        assertFalse(TargetNames.isSupported(TargetNames.CN_PACKAGE, "7.4.2.32"))
        assertFalse(TargetNames.isSupported(TargetNames.OVERSEA_PACKAGE, "7.4.7.67"))
    }
}
