package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedAdEvidenceStageTest {
    @Test fun emptyQueueAndDisabledHookNeverCountAsBlocked() {
        assertEquals(FeedAdEvidenceStage.PASSTHROUGH, FeedAdEvidenceStage.decision(false, false, false))
        assertEquals(FeedAdEvidenceStage.PASSTHROUGH, FeedAdEvidenceStage.decision(false, true, true))
        assertEquals(FeedAdEvidenceStage.EMPTY, FeedAdEvidenceStage.decision(true, true, false))
        assertEquals(FeedAdEvidenceStage.BLOCKED_NON_NULL, FeedAdEvidenceStage.decision(true, true, true))
        assertEquals(FeedAdEvidenceStage.BLOCKED_CALL, FeedAdEvidenceStage.decision(true, false, false))
    }
}
