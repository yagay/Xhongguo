package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper

/** Shared cancellation/epoch boundary for page and manager presentation.
 * Ownership and native rollback remain in their respective adapters. */
internal class PresentationTaskScope {
    private val tasks=EpochTaskGroup(Handler(Looper.getMainLooper()))
    fun next():Long=tasks.next()
    fun invalidate()=tasks.cancel()
    fun valid(ticket:Long)=tasks.valid(ticket)
    fun postDelayed(ticket:Long,block:()->Unit,delay:Long)=tasks.replace(ticket,block,delay)
}
