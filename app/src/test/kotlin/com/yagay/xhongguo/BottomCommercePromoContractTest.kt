package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.BottomCommercePromoContract
import org.junit.Assert.*
import org.junit.Test

class BottomCommercePromoContractTest {
    @Test fun onlyTypedBottomCommerceIngressQualifies() {
        val evidence = BottomCommercePromoContract.Evidence(
            marker = true, taskKeyMarker = true, readsBubbleFields = true,
            buildsCommercePayload = true, callsQueue = true
        )
        assertTrue(evidence.matches())
        assertFalse(evidence.copy(marker = false).matches())
        assertFalse(evidence.copy(taskKeyMarker = false).matches())
        assertFalse(evidence.copy(readsBubbleFields = false).matches())
        assertFalse(evidence.copy(buildsCommercePayload = false).matches())
        assertFalse(evidence.copy(callsQueue = false).matches())
    }

    @Test fun cachedRouteRequiresExactShapeAndValidNames() {
        val match = BottomCommercePromoContract.Match("pkg.Owner", "handle", "pkg.Callback")
        assertEquals(match, BottomCommercePromoContract.Match.decode(match.encode()))
        for (invalid in listOf("pkg.Owner|handle", "pkg.Owner||pkg.Callback", "pkg.Owner|<init>|pkg.Callback",
            "pkg.Owner|handle|pkg.Callback|extra", "[Lpkg.Owner;|handle|pkg.Callback", "pkg.Owner|handle|java.lang.Object")) {
            assertNull(invalid, BottomCommercePromoContract.Match.decode(invalid))
        }
    }

    @Test fun promoSwitchDoesNotDependOnMallSettings() {
        val promo = AdCleanupPolicy.Category.BOTTOM_PROMO
        val default = AdCleanupPolicy.selected { _, fallback -> fallback }
        assertTrue(AdCleanupPolicy.enabled(true, true, default, promo))
        assertFalse(AdCleanupPolicy.enabled(false, true, default, promo))
        assertFalse(AdCleanupPolicy.enabled(true, false, default, promo))
        val off = AdCleanupPolicy.selected { key, fallback -> if (key == promo.key) false else fallback }
        assertFalse(AdCleanupPolicy.enabled(true, true, off, promo))
        assertTrue(AdCleanupPolicy.enabled(true, true, off, AdCleanupPolicy.Category.PENDANT))
    }
}
