package com.yagay.xhongguo.hooks

/** Do not treat queue emptiness or a disabled Hook as an intercepted ad. */
internal enum class FeedAdEvidenceStage {
    MATCHED, REGISTERED, REGISTRATION_FAILED, WAITING_DISCOVERY, NO_MATCH, TRIGGERED,
    PASSTHROUGH, EMPTY, BLOCKED_CALL, BLOCKED_NON_NULL;

    companion object {
        fun decision(enabled:Boolean, readsQueue:Boolean, hasAd:Boolean):FeedAdEvidenceStage = when {
            !enabled->PASSTHROUGH
            !readsQueue->BLOCKED_CALL
            hasAd->BLOCKED_NON_NULL
            else->EMPTY
        }
    }
}
