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
    enum class Route { UI_CLEANUP,MINE_UI_SCAN,DIRTY_LAYOUT,TIMELINE_LABEL,TIMELINE_RECONCILE,TIMELINE_DATA,MINI_DISPLAY,AUDIO_BAR_DISPLAY,MEDIA_TICK,EPISODE_LABEL,METADATA_CAPTURE,MEDIA_PRESENTATION }
    private val main=Handler(Looper.getMainLooper())
    private val queue=CoalescedWorkQueue<Route,Runnable>()
    private var wakeAt:Long?=null
    private var running=false
    private val wake=Runnable { drain() }
    fun submit(route:Route,delay:Long,task:Runnable) {
        check(Looper.myLooper()==Looper.getMainLooper())
        queue.put(route,SystemClock.uptimeMillis()+delay.coerceAtLeast(0L),task)
        arm()
    }
    /** Align recurring presentation work within one bounded 125ms window.
     * The 160ms shared timeline cache can then serve several display consumers.
     * User input/transport and background service publication do not use this. */
    fun display(route:Route,delay:Long,task:Runnable) {
        val now=SystemClock.uptimeMillis()
        submit(route,DisplayCadence.delay(now,delay),task)
    }
    fun pending(route:Route):Boolean=queue.contains(route)
    fun ownsOptionalCompletion():Boolean=running && Looper.myLooper()==Looper.getMainLooper()
    fun cancel(route:Route) {
        check(Looper.myLooper()==Looper.getMainLooper())
        queue.cancel(route)
        arm()
    }
    private fun arm() {
        if(running)return
        val next=queue.nextAt()?.let { maxOf(it,SystemClock.uptimeMillis()+UiWorkBudget.optionalDelay()) }
        if(next==wakeAt)return
        main.removeCallbacks(wake)
        wakeAt=next
        if(next!=null)main.postAtTime(wake,next)
    }
    private fun drain() {
        wakeAt=null
        running=true
        try {
            if(UiWorkBudget.optionalDelay()>0L)return
            val task=queue.takeReady(SystemClock.uptimeMillis()) ?: return
            try { task.run() }
            catch(e:Exception) { LogUtil.error("optional-work route failed",e) }
            finally { UiWorkBudget.finishOptional() }
        } finally { running=false;arm() }
    }
}
