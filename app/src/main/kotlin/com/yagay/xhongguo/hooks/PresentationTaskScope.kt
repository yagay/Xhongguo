package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper

/** Shared cancellation/epoch boundary for page and manager presentation.
 * Ownership and native rollback remain in their respective adapters. */
internal class PresentationTaskScope {
    private val main=Handler(Looper.getMainLooper())
    private val epoch=PresentationEpoch()
    private var pending:Runnable?=null
    private fun cancel() {
        pending?.let { main.removeCallbacks(it) }
        pending=null
    }
    fun next():Long { cancel();return epoch.next() }
    fun invalidate() { cancel();epoch.invalidate() }
    fun valid(ticket:Long)=epoch.valid(ticket)
    fun postDelayed(ticket:Long,block:()->Unit,delay:Long) {
        if(!valid(ticket))return
        cancel()
        val task=Runnable {
            pending=null
            if(valid(ticket))block()
        }
        pending=task
        main.postDelayed(task,delay)
    }
}
