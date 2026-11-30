package com.yagay.xhongguo.hooks

/** Main-thread external audio recovery transaction. A signal can invalidate
 * waiting/verification without erasing the originally authorized playback. */
internal class ExternalAudioRecovery<T:Any> {
    var ticket:T?=null
        private set
    var quietSince=0L
        private set
    var attempts=0
        private set
    var pending=false
        private set
    private var generation=0L
    fun remember(value:T?) { ticket=value }
    fun active() { quietSince=0L }
    fun quiet(now:Long) { quietSince=now;attempts=0 }
    fun invalidate() { ++generation;pending=false }
    fun clear() { invalidate();ticket=null;quietSince=0L;attempts=0 }
    fun schedule(expected:T):Long? {
        if(ticket!==expected || pending || attempts>=3)return null
        pending=true
        return ++generation
    }
    fun completeWait(id:Long,expected:T):Boolean {
        if(!pending || generation!=id || ticket!==expected)return false
        pending=false
        return true
    }
    fun attempt() { attempts++ }
    /** Verification owns a different ticket from the completed wait. */
    fun verifying(expected:T):Long? {
        if(ticket!==expected || pending)return null
        pending=true
        return ++generation
    }
}
