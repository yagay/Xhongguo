package com.yagay.xhongguo.hooks

/** A transient interruption retains one exact playback ticket. A permanent
 * interruption cannot be converted back to a transient resume authorization. */
internal class AudioInterruptionSession<T:Any> {
    private data class Resume<T>(val ticket:T,val authorized:Boolean)
    private data class Recent<T>(val ticket:T,val at:Long)
    private var resume:Resume<T>?=null
    private var recent:Recent<T>?=null
    private var permanent=false
    @Synchronized fun candidate():T?=resume?.ticket
    @Synchronized fun isPermanent()=permanent
    @Synchronized fun transient(ticket:T?,authorized:Boolean) {
        if(permanent)return
        val retained=resume?.ticket ?: ticket ?: return
        resume=Resume(retained,authorized || resume?.authorized==true)
    }
    /** Inspect without consuming: a second interruption may cancel a
     * delayed gain callback before it can actually resume playback. */
    @Synchronized fun authorized():T?=resume?.takeIf { !permanent && it.authorized }?.ticket
    @Synchronized fun consumeAuthorized(expected:T):T? {
        if(authorized()!==expected)return null
        resume=null
        return expected
    }
    @Synchronized fun consumeAuthorized():T? {
        val value=resume
        resume=null
        return value?.ticket?.takeIf { !permanent && value.authorized }
    }
    @Synchronized fun clearResume() { resume=null }
    @Synchronized fun permanent() { permanent=true;resume=null }
    @Synchronized fun reset() { permanent=false;resume=null;recent=null }
    @Synchronized fun rememberRecent(ticket:T?,at:Long) { recent=ticket?.let { Recent(it,at) } }
    @Synchronized fun clearRecent() { recent=null }
    @Synchronized fun recentCandidate():T?=recent?.ticket
    fun recent(now:Long,valid:(T)->Boolean):T? {
        val entry=synchronized(this) { recent } ?: return null
        return entry.ticket.takeIf { now-entry.at in 0L..5500L && valid(it) }
    }
}
