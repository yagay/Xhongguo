package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class VideoRenderPolicyTest {
    @Test fun reportedTextureReturnIsRejected() {
        assertFalse(VideoRenderPolicy.coverage(369,656,1272,2474,1391,2474,1272,2474))
        assertTrue(VideoRenderPolicy.coverage(1391,2474,1272,2474,1391,2474,1272,2474))
        assertTrue(VideoRenderPolicy.coverage(1272,2474,1272,2474,1391,2474,1272,2474))
    }
    @Test fun orientationChangesDoNotRestorePortraitPixels() {
        assertFalse(VideoRenderPolicy.sameHost(1272,2474,2474,1272))
        assertTrue(VideoRenderPolicy.coverage(716,1272,2474,1272,1391,2474,1272,2474))
        assertFalse(VideoRenderPolicy.coverage(369,656,2474,1272,1391,2474,1272,2474))
    }
    @Test fun fixedHostDoesNotResizeWithViewport() {
        val source=FixedHostGeometry.Size(1272,2474)
        val small=FixedHostGeometry.fit(source,369,656)!!
        val large=FixedHostGeometry.fit(source,528,938)!!
        assertTrue(small.scale<large.scale)
        assertEquals(1272,source.width);assertEquals(2474,source.height)
    }
}
