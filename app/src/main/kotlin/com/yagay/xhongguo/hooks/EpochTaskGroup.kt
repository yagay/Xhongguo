package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.SystemClock

/** Independent cancellable timer family. Native authorization and identity
 * checks remain in the caller, not in this scheduling primitive. */
internal class EpochTaskGroup(private val handler:Handler) {
    private val token=Any()
    fun cancel()=handler.removeCallbacksAndMessages(token)
    fun postDelayed(block:()->Unit,delay:Long) {
        handler.postAtTime(Runnable(block),token,SystemClock.uptimeMillis()+delay.coerceAtLeast(0L))
    }
}
