package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class NativeMenuBoundsTest {
    @Test fun acceptsDedicatedSheetOnly() {
        assertTrue(NativeMenuBounds.accept(1080,2400,1080,1200,1200))
        assertTrue(NativeMenuBounds.accept(1080,2400,960,1000,700))
        assertFalse(NativeMenuBounds.accept(1080,2400,1080,2400,0))
        assertFalse(NativeMenuBounds.accept(1080,2400,300,1000,1000))
        assertFalse(NativeMenuBounds.accept(1080,2400,1080,1200,1500))
        assertFalse(NativeMenuBounds.accept(0,2400,1080,1200,1200))
    }
}
