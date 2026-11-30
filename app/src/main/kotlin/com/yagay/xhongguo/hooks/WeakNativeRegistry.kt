package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Identity-based, oldest-to-newest weak native object registry.
 * Native equals/hashCode is never used. Null and collected entries disappear.
 * Re-observation preserves associated state and moves the object to the end. */
internal class WeakNativeRegistry<V:Any> {
    private data class Entry<V>(val ref:WeakReference<Any>,val state:V)
    private val entries=ArrayList<Entry<V>>()
    @Synchronized fun touch(instance:Any?,update:(V?)->V):Boolean {
        if(instance==null)return false
        var previous:V?=null
        val iterator=entries.iterator()
        while(iterator.hasNext()) {
            val entry=iterator.next()
            val value=entry.ref.get()
            if(value==null || value===instance) {
                if(value===instance)previous=entry.state
                iterator.remove()
            }
        }
        entries.add(Entry(WeakReference(instance),update(previous)))
        return previous==null
    }
    @Synchronized fun stateOf(instance:Any):V? =
        entries.lastOrNull { it.ref.get()===instance }?.state

    @Synchronized fun snapshot():List<Pair<Any,V>> {
        val result=ArrayList<Pair<Any,V>>(entries.size)
        val iterator=entries.iterator()
        while(iterator.hasNext()) {
            val entry=iterator.next()
            val value=entry.ref.get()
            if(value==null)iterator.remove() else result.add(value to entry.state)
        }
        return result
    }
    @Synchronized fun clear() { entries.clear() }
    fun instances():List<Any> = snapshot().map { it.first }
}
