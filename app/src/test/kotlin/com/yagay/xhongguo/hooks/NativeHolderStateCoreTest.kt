package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeHolderStateCoreTest {
    @Test fun nestedStateWinsWhenOuterNativeCallbackReturnsLast() {
        val states=NativeHolderStateCore()
        val holder=Any()
        val pause=states.begin(holder,2)
        val play=states.begin(holder,1)
        assertNull(states.current(holder))
        assertTrue(states.finish(holder,play))
        assertFalse(states.finish(holder,pause))
        assertSame(play,states.current(holder))
    }

    @Test fun bindingInvalidatesPreviousEventsWithoutDiscardingNestedState() {
        val states=NativeHolderStateCore()
        val holder=Any()
        val old=states.begin(holder,1)
        assertTrue(states.finish(holder,old))
        val bind=states.begin(holder,0)
        assertNull(states.current(holder))
        assertSame(holder,states.snapshot().single().first)
        val new=states.begin(holder,1)
        assertTrue(states.finish(holder,new))
        assertFalse(states.finish(holder,bind))
        assertSame(new,states.current(holder))
    }
}
