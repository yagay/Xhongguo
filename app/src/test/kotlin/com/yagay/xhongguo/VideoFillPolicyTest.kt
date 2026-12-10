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
    @Test fun originalAndInvalidRemainNative() {
        assertNull(VideoFillPolicy.size(0,1080,1920,1920,1080))
        assertNull(VideoFillPolicy.size(2,0,1920,1920,1080))
        assertEquals(0,VideoFillPolicy.normalize(3))
        assertNotEquals(VideoFillPolicy.key(false),VideoFillPolicy.key(true))
    }
}
