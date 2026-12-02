package com.yagay.xhongguo.hooks

/** Close/forget share one terminal transaction. Reentrant native release
 * callbacks cannot issue a second release or retire a replacement session. */
internal class ManagerRetirementCore {
    var reason:String?=null
        private set
    val requested get()=reason!=null
    var wantsRelease=false
        private set
    var releaseAttempted=false
        private set
    private var draining=false
    private var retryPending=false
    private var retries=0
    fun request(reason:String,release:Boolean) {
        if(this.reason==null)this.reason=reason
        wantsRelease=wantsRelease || release
    }
    fun begin():Boolean {
        if(!requested || draining)return false
        draining=true
        return true
    }
    fun end() { draining=false }
    fun claimRelease():Boolean {
        if(!draining || !wantsRelease || releaseAttempted)return false
        releaseAttempted=true
        return true
    }
    fun reserveRetry():Boolean {
        if(retryPending || retries>=4)return false
        retries++
        retryPending=true
        return true
    }
    fun consumeRetry() { retryPending=false }
}
