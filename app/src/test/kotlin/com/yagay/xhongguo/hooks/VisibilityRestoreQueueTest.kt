package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class VisibilityRestoreQueueTest {
    @Test fun repeatedAttemptDoesNotReuseRetiredIdentity() {
        val q=VisibilityRestoreQueue<Any>();val view=Any()
        val old=q.begin(view,"controls",0)
        assertTrue(q.cancel(view,"controls",old))
        val next=q.begin(view,"controls",0)
        assertFalse(q.current(view,"controls",old))
        assertFalse(q.cancel(view,"controls",old))
        assertTrue(q.current(view,"controls",next))
    }
    @Test fun exhaustedRetryDoesNotRemoveIndependentOwner() {
        val q=VisibilityRestoreQueue<Any>();val view=Any()
        val exhausted=q.begin(view,"controls",3)
        assertFalse(q.hasEligible())
        val mask=q.begin(view,"mask",0)
        assertTrue(q.hasEligible())
        assertTrue(q.cancel(view,"controls",exhausted))
        assertTrue(q.current(view,"mask",mask))
    }
}
