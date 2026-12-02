package com.yagay.xhongguo.hooks

/** Main-thread authority for automatic recovery. All grants refer to the same
 * physical playback/user revision. External silence may authorize reacquisition
 * after a permanent focus loss, but never after an explicit user action. */
internal class AudioResumeAuthority<T:Any>(private val same:(T,T)->Boolean) {
    enum class Source { INTERRUPT, EXTERNAL }
    data class Grant<T:Any>(val ticket:T,val source:Source,val revision:Long=0L)
    private var revision=0L
    private var ticket:T?=null
    private var transient=false
    private var authorized=false
    private var external=false
    private var permanent=false
    private var recent:Pair<T,Long>?=null
    var quietSince=0L
        private set
    var externalAttempts=0
        private set
    private fun adopt(value:T):T {
        val old=ticket
        if(old!=null && same(old,value))return old
        ++revision;ticket=value;transient=false;authorized=false;external=false;externalAttempts=0
        return value
    }
    private fun prune() { if(!transient && !external)ticket=null }
    fun candidate():T?=ticket?.takeIf { transient }
    fun externalTicket():T?=ticket?.takeIf { external }
    fun grant():Grant<T>? {
        val t=ticket ?: return null
        return when {
            external->Grant(t,Source.EXTERNAL,revision)
            transient && authorized && !permanent->Grant(t,Source.INTERRUPT,revision)
            else->null
        }
    }
    fun owns(grant:Grant<T>):Boolean=grant().let { it?.ticket===grant.ticket && it?.source==grant.source && it?.revision==grant.revision }
    fun transient(value:T?,allow:Boolean) {
        if(permanent)return
        val retained=value ?: candidate() ?: return
        adopt(retained);if(!transient || (!authorized && allow))++revision;transient=true;authorized=authorized || allow
    }
    fun rememberExternal(value:T?) {
        if(value==null)return
        adopt(value);if(!external)++revision;external=true
    }
    fun active() { if(quietSince!=0L)++revision;quietSince=0L }
    fun quiet(now:Long) { if(quietSince!=now)++revision;quietSince=now;externalAttempts=0 }
    fun attemptExternal() { externalAttempts++ }
    fun clearExternal() { if(external)++revision;external=false;quietSince=0L;externalAttempts=0;prune() }
    fun clearResume() { if(transient || authorized)++revision;transient=false;authorized=false;prune() }
    fun permanent() { permanent=true;clearResume() }
    fun reset() { permanent=false;clearResume();recent=null }
    fun clearAll() { reset();clearExternal() }
    fun rememberRecent(value:T?,at:Long) { recent=value?.let { it to at } }
    fun clearRecent() { recent=null }
    fun recentCandidate():T?=recent?.first
    fun recent(now:Long,valid:(T)->Boolean):T?=recent?.let { (t,at)->t.takeIf { now-at in 0L..5500L && valid(t) } }
    fun finish(grant:Grant<T>,confirmed:Boolean) {
        if(!owns(grant))return
        if(confirmed)clearAll()
        else { clearExternal();permanent();clearRecent() }
    }
}
