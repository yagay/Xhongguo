package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class AuthorGroupPolicyTest {
    @Test fun acceptsSmallBadgeOverlappingBottomOfAvatar() {
        assertTrue(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,36,33,54))
        assertTrue(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,48,33,66))
    }
    @Test fun rejectsIndependentActionOrUnmeasuredViews() {
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,0,64,48,112))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,90,33,108))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,36,15,36))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,0,33,18))
    }
}
