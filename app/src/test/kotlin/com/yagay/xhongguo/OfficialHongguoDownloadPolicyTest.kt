package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class OfficialHongguoDownloadPolicyTest {
    @Test fun stableRecommendationUsesOfficialPagesOnly() {
        assertEquals("com.phoenix.read",OfficialHongguoDownloadPolicy.PACKAGE)
        assertEquals(listOf("https://hongguoduanju.com/download","https://sj.qq.com/appdetail/com.phoenix.read"),OfficialHongguoDownloadPolicy.sources)
        assertFalse(OfficialHongguoDownloadPolicy.sources.any { it.contains("github.com") })
    }
}
