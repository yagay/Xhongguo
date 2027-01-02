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
    private var suppressionCount=0
    @Volatile private var early:Evidence?=null
    @Volatile private var lifecycle:Evidence?=null
    fun arm(engine:Any?):Boolean {
        val next=evidence(engine) ?: return false
        if(!earlyMatches(engine)) {
            early=next
            lifecycle=null
        }
        return true
    }
    fun earlyMatches(engine:Any?):Boolean {
        val e=early ?: return false
        return e.ticket.engine.get()===engine && PlaybackTransport.valid(e.ticket) &&
            BackgroundPausePolicy.inHandoff(SystemClock.uptimeMillis(),e.at)
    }
    fun lifecycleSeen(engine:Any?,window:Long)=recent(lifecycle,engine,window)
    fun noteLifecycle(engine:Any?) { lifecycle=evidence(engine) }
    fun clearEarly() { early=null;lifecycle=null }
    fun sealEarly() { early=null }

    private val budget=BackgroundRecoveryBudget()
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
        if(valid(engine)) {
            if(!recovery)return true
            return budget.promote(SystemClock.uptimeMillis())
        }
        val next=PlaybackTransport.ticket(engine) ?: return false
        tasks.cancel()
        ticket=next
        budget.start(SystemClock.uptimeMillis(),recovery)
        suppressionCount=0
        return true
    }
    fun end() {
        tasks.cancel();ticket=null;budget.retire();suppressionCount=0;clearEarly()
    }
    fun onConfirmedPlay(engine:Any,processBackground:Boolean) {
        val old=ticket ?: return
        if(valid(engine))return
        // Native automatic next may replace the decoder or VID. Continue the
        // *existing* background intent only, never its old pause protection
        // or a fresh resume budget. Explicit user input invalidates the lease.
        if(!processBackground || old.userEpoch!=PlaybackCoordinator.gate.epoch()) { end();return }
        val next=PlaybackTransport.ticket(engine) ?: run { end();return }
        tasks.cancel();ticket=next;budget.retire();suppressionCount=0
        clearPause();clearLeave();clearEarly()
    }
    private fun valid(engine:Any?):Boolean=ticket?.engine?.get()===engine &&
        engine!=null && PlaybackTransport.valid(ticket)
    fun protects(engine:Any)=valid(engine) && hasProtection() && SystemClock.uptimeMillis()<=budget.protectUntil
    fun hasProtection()=budget.protectUntil>0L
    fun suppressed()=++suppressionCount
    fun withinLifecycleWindow(engine:Any?,now:Long,window:Long)=valid(engine) && now-budget.started in 0L..window
    fun scheduleRecovery(engine:Any?,action:(PlaybackTransport.Ticket)->Unit):Boolean {
        val captured=ticket ?: return false
        if(!valid(engine) || !budget.spend(SystemClock.uptimeMillis()))return false
        tasks.postDelayed({
            if(ticket===captured && valid(engine) && !hasProtection())action(captured)
        },350L)
        return true
    }
}
