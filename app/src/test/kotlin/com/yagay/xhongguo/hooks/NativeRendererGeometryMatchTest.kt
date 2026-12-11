package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeRendererGeometryMatchTest {
    private val direct = NativeRendererGeometry.Match(
        "Lr/Surface;", "measure", "Lr/Texture;", "measure",
        "Lr/Geometry;", "dimensions", "Lr/Layout;", "placement", listOf("Lr/Geometry;")
    )

    @Test fun directCalculatorRoundTripsWithoutAnInterfaceImplementation() {
        val match = NativeRendererGeometry.Match.decode(direct.encode())
        assertEquals(direct, match)
        assertTrue(match!!.direct)
    }

    @Test fun interfaceBackedCalculatorKeepsItsExistingEncoding() {
        val modern = direct.copy(implementations = listOf("Lr/Impl;", "Lr/Alternate;"))
        val match = NativeRendererGeometry.Match.decode(modern.encode())
        assertEquals(modern, match)
        assertFalse(match!!.direct)
    }

    @Test fun rejectsMixedOrAliasedDirectShapes() {
        assertNull(NativeRendererGeometry.Match.decode(direct.copy(
            implementations = listOf(direct.helper, "Lr/Impl;")
        ).encode()))
        assertNull(NativeRendererGeometry.Match.decode(direct.copy(surface = direct.helper).encode()))
        assertNull(NativeRendererGeometry.Match.decode(direct.copy(result = direct.helper).encode()))
    }
}
