package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
class VideoFillPolicyTest {
    @Test fun stretchFillsWithoutCrop() {
        assertEquals(VideoFillPolicy.Size(2400,1080),VideoFillPolicy.size(1,2400,1080,1080,1920))
    }
    @Test fun cropPreservesAspectAndCoversBothAxes() {
        assertEquals(VideoFillPolicy.Size(2400,4267),VideoFillPolicy.size(2,2400,1080,1080,1920))
        assertEquals(VideoFillPolicy.Size(3414,1920),VideoFillPolicy.size(2,1080,1920,1920,1080))
    }
    @Test fun portraitStretchHonorsNativeFullscreenCapabilityOnly() {
        assertEquals(0,VideoFillPolicy.effectiveMode(false,1,VideoFillPolicy.LandscapeSupport.SUPPORTED))
        assertEquals(1,VideoFillPolicy.effectiveMode(false,1,VideoFillPolicy.LandscapeSupport.UNSUPPORTED))
        assertEquals(0,VideoFillPolicy.effectiveMode(false,1,VideoFillPolicy.LandscapeSupport.UNKNOWN))
        assertEquals(1,VideoFillPolicy.effectiveMode(true,1,VideoFillPolicy.LandscapeSupport.SUPPORTED))
        assertEquals(2,VideoFillPolicy.effectiveMode(false,2,VideoFillPolicy.LandscapeSupport.SUPPORTED))
    }
    @Test fun nativeModelRejectsVerticalAndIncompatibleRelatedMaterial() {
        assertEquals(VideoFillPolicy.LandscapeSupport.UNSUPPORTED,VideoFillPolicy.modelSupport(true,false,false))
        assertEquals(VideoFillPolicy.LandscapeSupport.UNSUPPORTED,VideoFillPolicy.modelSupport(false,true,true))
        assertEquals(VideoFillPolicy.LandscapeSupport.UNSUPPORTED,VideoFillPolicy.modelSupport(false,true,null))
        assertEquals(VideoFillPolicy.LandscapeSupport.UNKNOWN,VideoFillPolicy.modelSupport(false,false,false))
        assertEquals(VideoFillPolicy.LandscapeSupport.UNKNOWN,VideoFillPolicy.modelSupport(false,true,false))
    }
    @Test fun originalAndInvalidRemainNative() {
        assertNull(VideoFillPolicy.size(0,1080,1920,1920,1080))
        assertNull(VideoFillPolicy.size(2,0,1920,1920,1080))
        assertEquals(0,VideoFillPolicy.normalize(3))
        assertNotEquals(VideoFillPolicy.key(false),VideoFillPolicy.key(true))
    }
}
