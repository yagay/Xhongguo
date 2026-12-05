package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil

/** Latest payload, earliest deadline. Caller owns threading. */
internal class CoalescedWorkQueue<K,V> {
    private data class Entry<V>(val at:Long,val value:V)
    private val entries=LinkedHashMap<K,Entry<V>>()
    fun put(key:K,at:Long,value:V) {
        entries[key]=Entry(minOf(at,entries[key]?.at ?: at),value)
    }
    fun cancel(key:K) { entries.remove(key) }
    fun contains(key:K)=entries.containsKey(key)
    fun nextAt():Long?=entries.values.minOfOrNull { it.at }
    fun takeReady(now:Long):V? {
        val entry=entries.entries.minByOrNull { it.value.at } ?: return null
        if(entry.value.at>now)return null
        val value=entry.value.value
        entries.remove(entry.key)
        return value
    }
}

internal object DisplayCadence {
    fun delay(now:Long,requested:Long):Long {
        if(requested<400L)return requested.coerceAtLeast(0L)
        val due=now+requested
        val remainder=due%125L
        return requested+if(remainder==0L)0L else 125L-remainder
    }
}

/** Optional work only; never gates native input, transport or audio arbitration. */
internal object RuntimeWorkScheduler {
    enum class Route { UI_CLEANUP,MINE_UI_SCAN,DIRTY_LAYOUT,UI_WATCHDOG,TIMELINE_LABEL,TIMELINE_RECONCILE,TIMELINE_DATA,MINI_DISPLAY,AUDIO_BAR_DISPLAY,MEDIA_TICK,EPISODE_LABEL,METADATA_CAPTURE,MEDIA_PRESENTATION }
    private val main=Handler(Looper.getMainLooper())
    private val wake=Runnable { loop.drain() }
    private val loop:OptionalWorkLoop<Route> by lazy {
        OptionalWorkLoop(SystemClock::uptimeMillis,UiWorkBudget::optionalDelay,
            {due->main.removeCallbacks(wake);if(due!=null)main.postAtTime(wake,due)},
            {error->LogUtil.error("optional-work route failed",error)},UiWorkBudget::finishOptional)
    }
    fun submit(route:Route,delay:Long,task:Runnable) {
        check(Looper.myLooper()==Looper.getMainLooper())
        loop.submit(route,delay,task)
    }
    /** Align recurring presentation work within one bounded 125ms window.
     * The 160ms shared timeline cache can then serve several display consumers.
     * User input/transport and background service publication do not use this. */
    fun display(route:Route,delay:Long,task:Runnable) {
        val now=SystemClock.uptimeMillis()
        submit(route,DisplayCadence.delay(now,delay),task)
    }
    fun submitOnce(route:Route,delay:Long,task:Runnable,alignDisplay:Boolean=false) {
        check(Looper.myLooper()==Looper.getMainLooper())
        if(pending(route))return
        if(alignDisplay)display(route,delay,task) else submit(route,delay,task)
    }
    /** Foreground display consumers share a single optional work loop and
     * cadence; paused displays need only a low-rate reconciliation watchdog. */
    fun displayDemand(route:Route,task:Runnable,playing:Boolean?,active:Boolean=true,
                      playingDelay:Long=750L,pausedDelay:Long=2500L) {
        if(!active) { cancel(route);return }
        display(route,if(playing==false)pausedDelay else playingDelay,task)
    }
    fun pending(route:Route):Boolean=loop.pending(route)
    fun ownsOptionalCompletion():Boolean=Looper.myLooper()==Looper.getMainLooper() && loop.running
    fun cancel(route:Route) {
        check(Looper.myLooper()==Looper.getMainLooper())
        loop.cancel(route)
    }
}
