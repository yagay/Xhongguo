package com.yagay.xhongguo.hooks

import android.view.Choreographer
import android.os.Looper

/** One main-thread Choreographer callback for both diagnostic consumers.
 * Does not delay native input, decoder work or renderer frame listeners. */
internal object SharedFrameClock {
    private val listeners=linkedSetOf<(Long)->Unit>()
    private var scheduled=false
    private val frame=object:Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos:Long) {
            scheduled=false
            try {
                for(listener in listeners.toList())if(listener in listeners)listener(frameTimeNanos)
            } finally { arm() }
        }
    }
    fun subscribe(listener:(Long)->Unit) {
        check(Looper.myLooper()==Looper.getMainLooper())
        listeners.add(listener);arm()
    }
    fun unsubscribe(listener:(Long)->Unit) {
        listeners.remove(listener)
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
