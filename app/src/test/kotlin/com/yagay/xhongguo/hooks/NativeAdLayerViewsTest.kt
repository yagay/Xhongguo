package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeAdLayerViewsTest {
    private open class Root
    private class DedicatedView : Root()
    private class RenamedLayer(val renamed: DedicatedView, val unrelated: String)
    private class AmbiguousLayer(val first: DedicatedView, val second: DedicatedView)
    private class StaticOnlyLayer {
        companion object {
            @JvmField val shared = DedicatedView()
        }
    }

    @Test fun selectsOneDedicatedInstanceViewByType() {
        val field = NativeAdLayerViews.selectLayerField(RenamedLayer::class.java, Root::class.java)
        assertEquals("renamed", field?.name)
    }

    @Test fun rejectsAmbiguousAndStaticFields() {
        assertNull(NativeAdLayerViews.selectLayerField(AmbiguousLayer::class.java, Root::class.java))
        assertNull(NativeAdLayerViews.selectLayerField(StaticOnlyLayer::class.java, Root::class.java))
    }
}
