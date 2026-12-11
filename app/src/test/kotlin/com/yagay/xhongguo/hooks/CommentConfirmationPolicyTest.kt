package com.yagay.xhongguo.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentConfirmationPolicyTest {
    @Test fun sameVideoIsRequired() {
        assertTrue(CommentConfirmationPolicy.sameVideo("requested","requested"))
        assertFalse(CommentConfirmationPolicy.sameVideo("requested","next"))
        assertFalse(CommentConfirmationPolicy.sameVideo("requested",null))
        assertFalse(CommentConfirmationPolicy.sameVideo("",""))
    }
    @Test fun staleOrRotatedRequestCannotConfirm() {
        assertTrue(CommentConfirmationPolicy.inWindow(2,2,3000))
        assertFalse(CommentConfirmationPolicy.inWindow(2,1,100))
        assertFalse(CommentConfirmationPolicy.inWindow(2,2,3001))
        assertFalse(CommentConfirmationPolicy.inWindow(2,2,-1))
    }
}
