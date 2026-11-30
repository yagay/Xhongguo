package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeHostBindRevisionTest {
    @Test fun newerBindOnSameWrapperSupersedesOuterCallback() {
        val revisions=NativeHostBindRevision()
        val wrapper=Any()
        val outer=revisions.begin(wrapper)
        val nested=revisions.begin(wrapper)

        assertFalse(revisions.current(wrapper,outer))
        assertTrue(revisions.current(wrapper,nested))
    }

    @Test fun parallelWrappersKeepIndependentRevisions() {
        val revisions=NativeHostBindRevision()
        val a=Any();val b=Any()
        val first=revisions.begin(a)
        val second=revisions.begin(b)

        assertTrue(revisions.current(a,first))
        assertTrue(revisions.current(b,second))
        assertFalse(revisions.current(a,second))
    }
}
