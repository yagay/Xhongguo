package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedAdOfferContractTest {
    private interface Ad
    private interface AugmentedAd : Ad
    private class OfficialShape {
        fun `offer$ad_impl_hongguoRelease`(ad: Ad) = Unit
        fun `offer$ad_impl_hongguoRelease`(item: String) = Unit
        fun offerOther(ad: Ad) = Unit
    }
    private class WrongResult {
        fun `offer$ad_impl_hongguoRelease`(ad: Ad): Boolean = true
    }
    private class WrongParameter {
        fun `offer$ad_impl_hongguoRelease`(ad: AugmentedAd) = Unit
    }
    private class DifferentName {
        fun offerOther(ad: Ad) = Unit
    }
    private class StaticOnly {
        companion object { @JvmStatic fun `offer$ad_impl_hongguoRelease`(ad: Ad) = Unit }
    }

    @Test fun identifiesOnlyTheDedicatedStableQueueMethod() {
        val method = FeedAdOfferContract.select(OfficialShape::class.java, Ad::class.java)
        assertEquals("offer\$ad_impl_hongguoRelease", method?.name)
        assertEquals(Ad::class.java, method?.parameterTypes?.single())
        assertEquals(Void.TYPE, method?.returnType)
    }

    @Test fun rejectsOtherShapesWithoutGuessing() {
        listOf(WrongResult::class.java, WrongParameter::class.java,
            DifferentName::class.java, StaticOnly::class.java).forEach {
            assertNull(FeedAdOfferContract.select(it, Ad::class.java))
        }
        assertNull(FeedAdOfferContract.select(OfficialShape::class.java, String::class.java))
    }
}
