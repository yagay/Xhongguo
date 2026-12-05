package com.yagay.xhongguo.hooks

/** Pure retry budget shared across model replacements in the same playback generation. */
internal class QualityCorrectionBudget(private val limit:Int=2,private val intervalMs:Long=1500L) {
    enum class Decision { REQUEST, WAIT, EXHAUSTED }
    var attempts=0
        private set
    private var last=0L
    fun exhausted()=attempts>=limit
    fun waitMs(now:Long)=if(attempts==0)0L else (intervalMs-(now-last)).coerceAtLeast(0L)
    fun next(now:Long):Decision {
        if(exhausted())return Decision.EXHAUSTED
        if(waitMs(now)>0)return Decision.WAIT
        attempts++;last=now
        return Decision.REQUEST
    }
}
