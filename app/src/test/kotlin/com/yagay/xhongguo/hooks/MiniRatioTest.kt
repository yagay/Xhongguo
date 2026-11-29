package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class MiniRatioTest {
    @Test fun automaticMatchesFixedHost() {
        val s=FixedHostGeometry.Size(1272,2474)
        val v=FixedHostGeometry.viewport(s,369,1000,2000,0)
        assertEquals(369,v.width)
        assertEquals(718,v.height)
        val t=FixedHostGeometry.fit(s,v.width,v.height)!!
        assertTrue(kotlin.math.abs(t.x)<1f)
    }
    @Test fun fixedFitAndFillUseDifferentScale() {
        val s=FixedHostGeometry.Size(1272,2474)
        val v=FixedHostGeometry.viewport(s,369,1000,2000,2)
        val fit=FixedHostGeometry.fit(s,v.width,v.height)!!
        val fill=FixedHostGeometry.fit(s,v.width,v.height,true)!!
        assertTrue(fill.scale>fit.scale)
        assertTrue(fill.y<0f)
        assertEquals(369f,s.width*fill.scale,0.1f)
    }
}
