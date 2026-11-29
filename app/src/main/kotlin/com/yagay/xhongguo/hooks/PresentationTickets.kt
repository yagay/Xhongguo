package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Identity-based per-engine revision; old frame checks cannot mutate a
 * newer host. Main-thread owner, no strong engine references. */
internal class PresentationTickets {
    private data class Entry(val engine:WeakReference<Any>,val serial:Long)
    private val entries=ArrayList<Entry>()
    private var serial=0L
    fun ticket(engine:Any):Long=entries.firstOrNull { it.engine.get()===engine }?.serial ?: 0L
    fun advance(engine:Any):Long {
        entries.removeAll { it.engine.get()==null || it.engine.get()===engine }
        val value=++serial
        entries.add(Entry(WeakReference(engine),value))
        return value
    }
}
