package com.yagay.xhongguo.hooks

import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import com.yagay.xhongguo.LogUtil

/** Main-thread navigation quiet window; never gate native playback or input. */
internal object UiWorkBudget {
    private var until=0L
    private var lastMark=0L
    private var firstMark=0L
    private var sampling=false
    private var start=0L
    private var lastFrame=0L
    private var longest=0L
    private var gaps=0
    private var frames=0
    fun delay():Long=(until-SystemClock.uptimeMillis()).coerceAtLeast(0L)
    fun busy()=delay()>0L
    fun navigation(reason:String) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val now=SystemClock.uptimeMillis()
        if(now-lastMark<75L)return
        if(now>=until)firstMark=now
        lastMark=now
        until=maxOf(until,minOf(now+320L,firstMark+900L))
        if(!sampling) {
            sampling=true;start=now;lastFrame=0;longest=0;gaps=0;frames=0
            Choreographer.getInstance().postFrameCallback(frame)
            LogUtil.info("性能切页开始 reason="+reason)
        }
    }
    fun renderWork() {
        if(Looper.myLooper()==Looper.getMainLooper())
            until=maxOf(until,SystemClock.uptimeMillis()+150L)
    }
    private val frame=object:Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos:Long) {
            if(lastFrame!=0L) {
                val gap=(frameTimeNanos-lastFrame)/1_000_000L
                longest=maxOf(longest,gap)
                if(gap>=24L)gaps++
            }
            lastFrame=frameTimeNanos;frames++
            if(SystemClock.uptimeMillis()-start<1100L)Choreographer.getInstance().postFrameCallback(this)
            else {
                sampling=false
                LogUtil.info("性能切页采样 callbacks=$frames gap24ms=$gaps maxGapMs=$longest (Choreographer interval, not video FPS)")
            }
        }
    }
    fun record(label:String,started:Long) {
        val elapsed=SystemClock.uptimeMillis()-started
        if(elapsed>=12L)LogUtil.info("性能耗时 $label ${elapsed}ms")
    }
}
