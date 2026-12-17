package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import org.junit.Assert.*
import org.junit.Test

class PromotionLaunchGateTest {
    @Test fun requireVerifiedExplicitHostPageAndIndependentSwitch() {
        val pages=PromotionLaunchGate.pages
        assertEquals(11,pages.size)
        for((name,category) in pages) {
            fun decide(pkg:String?,page:String?,verified:Set<String>,on:Category?) =
                PromotionLaunchGate.target(pkg,page,verified) { it==on }
            assertEquals(category,decide(TargetNames.CN_PACKAGE,name,pages.keys,category))
            assertNull(decide(TargetNames.CN_PACKAGE,name,pages.keys,null))
            assertNull(decide("another.app",name,pages.keys,category))
            assertNull(decide(TargetNames.CN_PACKAGE,name,emptySet(),category))
            assertNull(decide(TargetNames.CN_PACKAGE,null,pages.keys,category))
            assertNull(decide(TargetNames.CN_PACKAGE,name+"Other",pages.keys,category))
        }
        assertEquals(Category.REWARD_LINK,pages["com.dragon.read.ad.exciting.video.AdBrowserActivity"])
        assertNull(PromotionLaunchGate.target(TargetNames.CN_PACKAGE,"com.dragon.read.ad.exciting.video.AdBrowserActivity",pages.keys) { it==Category.LANDING })
    }
}
