package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method

/** Both native callbacks can fire for one gesture. Toggle once, block all phases. */
internal object VideoDoubleTapDispatch {
    private val gate=DoubleTapOnce()
    private val logged=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun consume(method:Method,event:MotionEvent?,toggle:Boolean) {
        LogUtil.incr("videoDoubleTapConsumed")
        val route=method.declaringClass.name+"."+method.name
        val phase=event?.actionMasked ?: -1
        if(logged.add(route+":"+phase))LogUtil.info("视频双击: consumed route=$route phase=$phase toggle=$toggle")
        if(!toggle || event==null || Looper.myLooper()!=Looper.getMainLooper())return
        // ACTION_DOWN of the second tap is the canonical event; onDoubleTap
        // may carry the first tap. Deduplicate by a bounded event-time window.
        if(method.name=="onDoubleTapEvent" && phase!=MotionEvent.ACTION_DOWN)return
        if(gate.accept(event.eventTime,android.view.ViewConfiguration.getDoubleTapTimeout().toLong()))
            FeatureFaultGuard.run("video-double-tap-reveal") { ControlRevealController.requestToggle() }
    }
}
internal class DoubleTapOnce {
    private var last=Long.MIN_VALUE
    fun accept(eventTime:Long,window:Long):Boolean {
        if(last!=Long.MIN_VALUE && kotlin.math.abs(eventTime-last)<=window)return false
        last=eventTime
        return true
    }
}
