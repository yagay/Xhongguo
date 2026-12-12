package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.DynamicPromoPolicy
import org.junit.Assert.*
import org.junit.Test

class DynamicPromoPolicyTest {
    @Test fun couponIsExactAndRespectsSwitch() {
        val code = "coupon_pendant_tip"
        assertTrue(DynamicPromoPolicy.blockCoupon(true, code))
        assertFalse(DynamicPromoPolicy.blockCoupon(false, code))
        assertFalse(DynamicPromoPolicy.blockCoupon(true, null))
        assertFalse(DynamicPromoPolicy.blockCoupon(true, "oneClickClaim"))
        assertFalse(DynamicPromoPolicy.blockCoupon(true, code + "_other"))
    }

    @Test fun onlyTypedActivityEntriesAreRemovedWithoutMutatingInput() {
        data class Entry(val material: String?, val activity: String?)
        val promo = Entry("creative", "activity")
        val noActivity = Entry("creative", "")
        val noMaterial = Entry(null, "activity")
        val normal = Any()
        val candidates = listOf(promo, noActivity, normal, noMaterial)
        val kept = DynamicPromoPolicy.filterCarousel(candidates) { row ->
            (row as? Entry)?.let { DynamicPromoPolicy.isActivity(it.material, it.activity) } == true
        }
        assertEquals(listOf(noActivity, normal, noMaterial), kept)
        assertSame(promo, candidates.first())
        assertSame(candidates, DynamicPromoPolicy.filterCarousel(candidates) { false })
    }

    @Test fun onlyTheComposeFirstArgumentChangeBitsAreReset() {
        assertEquals(0x71, DynamicPromoPolicy.invalidateFirstArg(0x7f))
        assertEquals(0, DynamicPromoPolicy.invalidateFirstArg(0))
    }
}
