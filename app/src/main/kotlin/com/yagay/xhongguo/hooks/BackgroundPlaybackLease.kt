package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.SystemClock

/** A process-background request is bound to the confirmed video and user
 * action epoch. The budget is consumed exactly once, never reset by play. */
internal class BackgroundPlaybackLease(main:Handler) {
    private data class Evidence(val ticket:PlaybackTransport.Ticket,val at:Long)
    private var pause:Evidence?=null
    private var leave:Evidence?=null
    private val tasks=EpochTaskGroup(main)
    private var ticket:PlaybackTransport.Ticket?=null
    private var started=0L
    private var protectUntil=0L
    private var suppressionCount=0
    private var budget=0
    val active:Boolean get()=ticket?.userEpoch==PlaybackCoordinator.gate.epoch()
    private fun evidence(engine:Any?):Evidence?=PlaybackTransport.ticket(engine)?.let { Evidence(it,SystemClock.uptimeMillis()) }
    private fun recent(e:Evidence?,engine:Any?,window:Long):Boolean=
        e!=null && e.ticket.engine.get()===engine && PlaybackTransport.valid(e.ticket) &&
            SystemClock.uptimeMillis()-e.at in 0L..window
    fun notePause(engine:Any?,wasPlaying:Boolean) { if(wasPlaying)pause=evidence(engine) }
    fun noteLeave(engine:Any?) { leave=evidence(engine) }
    fun clearPause() { pause=null }
    fun clearLeave() { leave=null }
    fun recentPause(engine:Any?,window:Long)=recent(pause,engine,window)
    fun recentLeave(engine:Any?,window:Long)=recent(leave,engine,window)
    fun pauseAge()=pause?.let { SystemClock.uptimeMillis()-it.at } ?: -1L
    fun begin(engine:Any?,recovery:Boolean):Boolean {
        val next=PlaybackTransport.ticket(engine) ?: return false
        tasks.cancel()
        ticket=next
        started=SystemClock.uptimeMillis()
        protectUntil=if(recovery)started+600_000L else 0L
        suppressionCount=0
        budget=if(recovery)0 else 1
        return true
    }
    fun end() {
        tasks.cancel();ticket=null;started=0L;protectUntil=0L;suppressionCount=0;budget=0
    }
    fun onConfirmedPlay(engine:Any,processBackground:Boolean) {
        val old=ticket ?: return
        if(valid(engine))return
        // Native automatic next may replace the decoder or VID. Continue the
        // *existing* background intent only, never its old pause protection
        // or a fresh resume budget. Explicit user input invalidates the lease.
        if(!processBackground || old.userEpoch!=PlaybackCoordinator.gate.epoch()) { end();return }
        val next=PlaybackTransport.ticket(engine) ?: run { end();return }
        tasks.cancel();ticket=next;protectUntil=0L;suppressionCount=0
        budget=0
        clearPause();clearLeave()
    }
    private fun valid(engine:Any?):Boolean=ticket?.engine?.get()===engine &&
        engine!=null && PlaybackTransport.valid(ticket)
    fun protects(engine:Any)=valid(engine) && hasProtection() && SystemClock.uptimeMillis()<=protectUntil
    fun hasProtection()=protectUntil>0L
    fun suppressed()=++suppressionCount
    fun withinLifecycleWindow(engine:Any?,now:Long,window:Long)=valid(engine) && now-started in 0L..window
    fun scheduleRecovery(engine:Any?,action:()->Unit):Boolean {
        if(!valid(engine) || budget<=0 || hasProtection() || SystemClock.uptimeMillis()-started !in 0L..4000L)return false
        budget--
        val captured=ticket
        tasks.postDelayed({
            if(ticket===captured && valid(engine) && !hasProtection())action()
        },350L)
        return true
    }
}
