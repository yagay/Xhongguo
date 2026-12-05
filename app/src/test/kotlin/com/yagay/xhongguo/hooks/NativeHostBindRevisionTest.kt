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
    @org.junit.Test fun pendingOrFailedBindCannotAuthorizeOldArguments() {
        val revisions=NativeHostBindRevision()
        val wrapper=Any()
        val first=revisions.begin(wrapper)
        org.junit.Assert.assertFalse(revisions.settled(wrapper,first))
        org.junit.Assert.assertTrue(revisions.commit(wrapper,first))
        org.junit.Assert.assertTrue(revisions.settled(wrapper,first))
        val replacement=revisions.begin(wrapper)
        org.junit.Assert.assertFalse(revisions.settled(wrapper,first))
        org.junit.Assert.assertFalse(revisions.settled(wrapper,replacement))
        org.junit.Assert.assertFalse(revisions.commit(wrapper,first))
        org.junit.Assert.assertTrue(revisions.commit(wrapper,replacement))
        org.junit.Assert.assertTrue(revisions.settled(wrapper,replacement))
    }
}
