package com.yagay.xhongguo.hooks

import android.os.SystemClock

/** Keep slow-frame evidence; sample ordinary hot-path logs per semantic role.
 * All callers are main-thread scoped. Counters of actual effects are separate. */
internal class SwipeDiagnosticBudget(private val clock:()->Long={SystemClock.uptimeMillis()}) {
    private val last=HashMap<String,Long>()
    fun allow(role:String,elapsedMs:Long):Boolean {
        val now=clock()
        val before=last[role]
        if(before!=null && now-before<1000L && (elapsedMs<16L || now-before<100L))return false
        last[role]=now
        return true
    }
}
