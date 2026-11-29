package com.yagay.xhongguo.hooks

import android.os.Handler
import java.util.concurrent.atomic.AtomicReference

/** A serial publisher receives only the latest pending immutable platform update. */
internal class LatestMediaPublication:Runnable {
    private val pending=AtomicReference<(() -> Unit)?>(null)
    @Synchronized fun offer(worker:Handler,work:()->Unit) {
        pending.set(work)
        worker.removeCallbacks(this)
        worker.post(this)
    }
    @Synchronized fun clear(worker:Handler) {
        pending.set(null)
        worker.removeCallbacks(this)
    }
    override fun run() { pending.getAndSet(null)?.invoke() }
}
