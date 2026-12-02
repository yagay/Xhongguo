package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.SystemClock

/** Independent cancellable timer family. Native authorization and identity
 * checks remain in the caller, not in this scheduling primitive. */
internal class EpochTaskGroup(private val handler:Handler) {
    private val token=Any()
    private val generation=java.util.concurrent.atomic.AtomicLong()
    private val scheduleRevision=java.util.concurrent.atomic.AtomicLong()
    @Synchronized fun cancel() {
        generation.incrementAndGet()
        handler.removeCallbacksAndMessages(token)
    }
    fun epoch():Long=generation.get()
    fun valid(epoch:Long):Boolean=generation.get()==epoch
    @Synchronized fun next():Long { cancel();return epoch() }
    @Synchronized fun replace(ticket:Long,block:()->Unit,delay:Long) {
        if(!valid(ticket))return
        scheduleRevision.incrementAndGet()
        handler.removeCallbacksAndMessages(token)
        postDelayed(block,delay)
    }
    @Synchronized fun postDelayed(block:()->Unit,delay:Long) {
        val ticket=generation.get()
        val revision=scheduleRevision.get()
        handler.postAtTime(Runnable { if(valid(ticket) && scheduleRevision.get()==revision)block() },token,
            SystemClock.uptimeMillis()+delay.coerceAtLeast(0L))
    }
}
