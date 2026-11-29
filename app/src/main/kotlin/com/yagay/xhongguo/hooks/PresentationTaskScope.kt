package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper

/** Shared cancellation/epoch boundary for page and manager presentation.
 * Ownership and native rollback remain in their respective adapters. */
internal class PresentationTaskScope {
    private val main=Handler(Looper.getMainLooper())
    private val epoch=PresentationEpoch()
    private val tasks=EpochTaskGroup(main)
    private fun cancel()=tasks.cancel()
    fun next():Long { cancel();return epoch.next() }
    fun invalidate() { cancel();epoch.invalidate() }
    fun valid(ticket:Long)=epoch.valid(ticket)
    fun postDelayed(ticket:Long,block:()->Unit,delay:Long) {
        if(!valid(ticket))return
        cancel()
        tasks.postDelayed({ if(valid(ticket))block() },delay)
    }
}
