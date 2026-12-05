package com.yagay.xhongguo.hooks

import android.os.Handler

/** Coalesce by field; drain in stable metadata/state/notification order.
 * A new batch arriving during publication is posted after the current one. */
internal class OrderedLatestWork<K:Enum<K>,V:Any>(private val order:List<K>) {
    private val pending=HashMap<K,V>()
    fun put(key:K,value:V) { pending[key]=value }
    fun take():List<V> = order.mapNotNull { pending.remove(it) }
    fun clear()=pending.clear()
}
internal class LatestMediaPublication:Runnable {
    enum class Slot { METADATA,STATE,NOTIFICATION }
    private val pending=OrderedLatestWork<Slot,()->Unit>(Slot.entries)
    @Synchronized fun offer(worker:Handler,slot:Slot,work:()->Unit) {
        pending.put(slot,work)
        worker.removeCallbacks(this)
        worker.post(this)
    }
    @Synchronized fun clear(worker:Handler) {
        pending.clear()
        worker.removeCallbacks(this)
    }
    override fun run() {
        val batch=synchronized(this) { pending.take() }
        for(task in batch)task()
    }
}
