package com.yagay.xhongguo.hooks

import android.view.Choreographer
import android.os.Looper

/** One main-thread Choreographer callback for both diagnostic consumers.
 * Does not delay native input, decoder work or renderer frame listeners. */
internal object SharedFrameClock {
    private var listeners=emptyList<(Long)->Unit>()
    private var scheduled=false
    private val frame=object:Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos:Long) {
            scheduled=false
            try {
                val snapshot=listeners
                for(listener in snapshot)if(listener in listeners)runCatching { listener(frameTimeNanos) }
                    .onFailure { unsubscribe(listener);com.yagay.xhongguo.LogUtil.warn("frame diagnostic failed "+it.javaClass.simpleName) }
            } finally { arm() }
        }
    }
    fun subscribe(listener:(Long)->Unit) {
        check(Looper.myLooper()==Looper.getMainLooper())
        if(listener !in listeners)listeners=listeners+listener
        arm()
    }
    fun unsubscribe(listener:(Long)->Unit) {
        if(listener in listeners)listeners=listeners-listener
        if(listeners.isEmpty() && scheduled) {
            Choreographer.getInstance().removeFrameCallback(frame);scheduled=false
        }
    }
    private fun arm() {
        if(listeners.isNotEmpty() && !scheduled) {
            scheduled=true;Choreographer.getInstance().postFrameCallback(frame)
        }
    }
}
