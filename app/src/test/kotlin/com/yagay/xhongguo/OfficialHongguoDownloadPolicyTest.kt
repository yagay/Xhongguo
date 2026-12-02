package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class OfficialHongguoDownloadPolicyTest {
    @Test fun stableRecommendationUsesOfficialPagesOnly() {
        assertEquals("7.4.7.32",OfficialHongguoDownloadPolicy.VERSION)
        assertEquals(74732L,OfficialHongguoDownloadPolicy.VERSION_CODE)
        assertEquals("com.phoenix.read",OfficialHongguoDownloadPolicy.PACKAGE)
        assertEquals(listOf("https://hongguoduanju.com/download","https://sj.qq.com/appdetail/com.phoenix.read"),OfficialHongguoDownloadPolicy.sources)
        assertFalse(OfficialHongguoDownloadPolicy.sources.any { it.contains("github.com") })
    }
}
