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

    @Test fun optionalPopupAndKmpCarrierContractsAreValidatedAndRoundTrip() {
        val queue=BottomCommercePromoContract.PopupQueue("pkg.Dispatcher","enqueue","pkg.Payload","extras")
        val native=BottomCommercePromoContract.Match("pkg.Producer","prepare","pkg.Callback",popupQueue=queue)
        val kmp=BottomCommercePromoContract.Match(BottomCommercePromoContract.KMP_VIEW_MODEL,
            "publish","pkg.Carrier",modelTaskKey="task")
        assertEquals(native,BottomCommercePromoContract.Match.decode(native.encode()))
        assertEquals(kmp,BottomCommercePromoContract.Match.decode(kmp.encode()))
        assertNull(BottomCommercePromoContract.Match.decode(native.copy(popupQueue=queue.copy(metadata="bad.field")).encode()))
        assertNull(BottomCommercePromoContract.Match.decode(kmp.copy(owner="pkg.Other").encode()))
        assertNull(BottomCommercePromoContract.Match.decode(kmp.copy(popupQueue=queue).encode()))
    }

    @Test fun dedicatedCouponRouteUsesExactTaskIdentityOnly() {
        val key = "e_commerce_coupon_v1_tab"
        assertTrue(BottomCommercePromoContract.blocksAdmission(true, true, key))
        assertFalse(BottomCommercePromoContract.blocksAdmission(false, true, key))
        assertFalse(BottomCommercePromoContract.blocksAdmission(true, true, "message_red_dot"))
        assertFalse(BottomCommercePromoContract.blocksAdmission(true, true, key + "_other"))
        assertFalse(BottomCommercePromoContract.blocksAdmission(true, true, null))
        assertTrue(BottomCommercePromoContract.blocksAdmission(true, false, null))
        assertFalse(BottomCommercePromoContract.blocksAdmission(false, false, key))
    }

    @Test fun presentationGuardPreservesOtherBadgesAndClears() {
        val task=BottomCommercePromoContract.COUPON_TASK
        assertTrue(BottomCommercePromoContract.blocksPresentation(true,task,null,true))
        assertTrue(BottomCommercePromoContract.blocksPresentation(true,null,task,true))
        assertFalse(BottomCommercePromoContract.blocksPresentation(false,task,task,true))
        assertFalse(BottomCommercePromoContract.blocksPresentation(true,task,null,false))
        assertFalse(BottomCommercePromoContract.blocksPresentation(true,"sign_in",null,true))
        assertFalse(BottomCommercePromoContract.blocksPresentation(true,"message_red_dot",null,true))
        assertFalse(BottomCommercePromoContract.blocksPresentation(true,task+"_other",null,true))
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
