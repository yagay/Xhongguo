package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeTransitionContextTest {
    @Test fun exactEngineAndNestedScope() {
        val a=Any();val b=Any()
        assertFalse(NativeTransitionContext.matches(a))
        NativeTransitionContext.withOldEngine(a) {
            assertTrue(NativeTransitionContext.matches(a))
            assertFalse(NativeTransitionContext.matches(b))
            NativeTransitionContext.withOldEngine(b) {
                assertFalse(NativeTransitionContext.matches(a))
                assertTrue(NativeTransitionContext.matches(b))
            }
            assertTrue(NativeTransitionContext.matches(a))
        }
        assertFalse(NativeTransitionContext.matches(a))
    }
    @Test fun scopeRestoredAfterNativeException() {
        val a=Any();val error=IllegalStateException("native")
        var observed:Throwable?=null
        try { NativeTransitionContext.withOldEngine(a) { throw error } }
        catch(e:Throwable) { observed=e }
        assertSame(error,observed)
        assertFalse(NativeTransitionContext.matches(a))
    }
}
