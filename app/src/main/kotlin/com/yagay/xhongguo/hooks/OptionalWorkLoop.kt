package com.yagay.xhongguo.hooks

/** Deterministic optional-work loop with one wake-up and one running task.
 * The Android port supplies the monotonic clock, wake and touch/frame budget.
 * Critical native transport and audio actions never enter this queue. */
internal class OptionalWorkLoop<K>(
    private val clock:()->Long,
    private val defer:()->Long,
    private val wake:(Long?)->Unit,
    private val failed:(Exception)->Unit,
    private val completed:()->Unit
) {
    private val queue=CoalescedWorkQueue<K,Runnable>()
    private var armed:Long?=null
    var running=false
        private set
    fun pending(key:K)=queue.contains(key)
    fun submit(key:K,delay:Long,task:Runnable) {
        queue.put(key,clock()+delay.coerceAtLeast(0L),task)
        arm()
    }
    fun cancel(key:K) { queue.cancel(key);arm() }
    private fun arm() {
        if(running)return
        val next=queue.nextAt()?.let { maxOf(it,clock()+defer().coerceAtLeast(0L)) }
        if(next==armed)return
        armed=next
        wake(next)
    }
    fun drain() {
        if(running)return
        armed=null
        running=true
        try {
            if(defer()>0L)return
            val task=queue.takeReady(clock()) ?: return
            try { task.run() }
            catch(error:Exception) { failed(error) }
            finally { completed() }
        } finally { running=false;arm() }
    }
}
