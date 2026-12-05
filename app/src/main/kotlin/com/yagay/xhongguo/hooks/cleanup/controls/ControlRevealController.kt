package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import java.lang.ref.WeakReference

/** Temporary presentation state: never persist it or alter playback transport. */
internal object ControlRevealController {
    @Volatile private var master=false
    @Volatile private var menu=false
    private var owner=WeakReference<Activity>(null)
    @Volatile private var serial=0L
    private var current:()->Activity?={null}
    private var change:()->Unit={}
    fun configure(enabled:Boolean,menuEnabled:Boolean,currentOwner:()->Activity?,toggle:()->Unit) {
        master=enabled;menu=menuEnabled;current=currentOwner;change=toggle
        if(!master)clear()
    }
    fun revealed():Boolean=master && owner.get()?.let { it===current() && !it.isDestroyed && !it.isFinishing }==true
    fun revision()=serial
    fun menuEnabled()=master && menu
    fun toggle(activity:Activity):Boolean {
        val show=!revealed()
        owner=WeakReference(if(show)activity else null)
        serial++
        return show
    }
    fun clear() { if(owner.get()!=null) { owner.clear();serial++ } }
    fun captureToggle():()->Unit {
        val expected=WeakReference(current())
        val generation=NativePlaybackSession.generation()
        return { if(expected.get()!=null && expected.get()===current() && generation==NativePlaybackSession.generation())requestToggle() }
    }
    fun requestToggle() {
        if(master && Looper.myLooper()==Looper.getMainLooper())change()
    }
}
