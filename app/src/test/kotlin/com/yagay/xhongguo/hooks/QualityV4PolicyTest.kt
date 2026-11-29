package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class QualityV4PolicyTest {
    private enum class R { Standard, SuperHigh, ExtremelyHigh, Auto }
    private val available=listOf<Any>(R.Standard,R.SuperHigh,R.ExtremelyHigh)
    @Test fun strictHighestUsesActualCandidates() {
        assertSame(R.ExtremelyHigh,ResolutionPolicy.highest(available.toTypedArray()))
        assertSame(R.SuperHigh,ResolutionPolicy.highest(arrayOf(R.Auto,R.SuperHigh)))
    }
    @Test fun balancedKeepsNativePreloadAndReusesVerifiedPreparation() {
        assertSame(R.SuperHigh,ResolutionPolicy.balanced(available,R.SuperHigh,true,null,null))
        assertSame(R.SuperHigh,ResolutionPolicy.balanced(available,R.ExtremelyHigh,false,R.SuperHigh,R.ExtremelyHigh))
        assertSame(R.ExtremelyHigh,ResolutionPolicy.balanced(available,R.Standard,false,R.Auto,null))
        assertNull(ResolutionPolicy.balanced(available,R.Auto,true,null,null))
    }
    @Test fun multipleNativePathsRoundTripAndMalformedCacheRejected() {
        val model="Lcom/ss/ttvideoengine/model/VideoModel;"
        val c=DexSignatureIndex.QualityController("sample.Controller","engine","config",
            listOf(DexSignatureIndex.PreparePath("prepare",listOf(model,"J")),
                DexSignatureIndex.PreparePath("start",listOf(model,"J","Z"))),"sample.Selector","play")
        assertEquals(c,DexSignatureIndex.QualityController.decode(c.encode()))
        assertNull(DexSignatureIndex.QualityController.decode("owner|field|model|broken|selector|play"))
        assertNull(DexSignatureIndex.QualityController.decode("owner|field|model|prepare=I~prepare=I|selector|play"))
        assertTrue(DexSignatureIndex.preparedVideoInfoOwners(ByteArray(112)).isEmpty())
    }
}
