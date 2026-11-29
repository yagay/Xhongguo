package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class FixedHostGeometryTest {
    @Test fun viewportResizeLeavesRenderDimensionsUnchanged() {
        val host=FixedHostGeometry.size(1272,2474)!!
        val small=FixedHostGeometry.fit(host,369,656)!!
        val large=FixedHostGeometry.fit(host,528,938)!!
        assertTrue(small.scale<large.scale)
        assertEquals(1272,host.width)
        assertEquals(2474,host.height)
        assertEquals(656f,host.height*small.scale,0.1f)
        assertEquals(938f,host.height*large.scale,0.1f)
        assertTrue(small.x>=0f)
        assertEquals(0f,small.y,0.1f)
    }
    @Test fun unsupportedGeometryDoesNotCreateOversizedHost() {
        assertNull(FixedHostGeometry.size(0,100))
        assertNull(FixedHostGeometry.size(5000,2000))
        assertNull(FixedHostGeometry.fit(FixedHostGeometry.Size(1080,1920),0,0))
    }
    @Test fun landscapeFitPreservesRatio() {
        val host=FixedHostGeometry.Size(1920,1080)
        val fit=FixedHostGeometry.fit(host,320,560)!!
        assertEquals(320f,host.width*fit.scale,0.1f)
        assertEquals(180f,host.height*fit.scale,0.1f)
        assertEquals(190f,fit.y,0.1f)
    }
}
