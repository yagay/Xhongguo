package com.yagay.xhongguo.hooks

/** One automatic recovery per confirmed background playback. The immediate
 * and delayed paths spend the same allowance. */
internal class BackgroundRecoveryBudget {
    var started=0L
        private set
    var protectUntil=0L
        private set
    private var available=false

    fun start(now:Long,recovery:Boolean) {
        started=now
        available=!recovery
        protectUntil=if(recovery)now+600_000L else 0L
    }

    fun spend(now:Long):Boolean {
        if(!available || protectUntil>0L || now-started !in 0L..4000L)return false
        available=false
        return true
    }

    fun promote(now:Long):Boolean {
        if(!spend(now))return false
        protectUntil=now+600_000L
        return true
    }

    fun retire() {
        available=false
        protectUntil=0L
    }
}
