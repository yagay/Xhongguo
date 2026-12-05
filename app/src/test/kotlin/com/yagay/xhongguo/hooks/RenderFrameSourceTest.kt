package com.yagay.xhongguo.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderFrameSourceTest {
    @Test fun changingEitherNativeObjectInvalidatesPreviousFrames() {
        data class NativeObject(val value: Int)
        val listener = NativeObject(1)
        val surface = NativeObject(2)
        val source = RenderVerificationController.FrameSource(listener, surface)

        assertTrue(source.same(RenderVerificationController.FrameSource(listener, surface)))
        assertFalse(source.same(RenderVerificationController.FrameSource(listener.copy(), surface)))
        assertFalse(source.same(RenderVerificationController.FrameSource(listener, surface.copy())))
        assertFalse(source.same(null))
    }
}
