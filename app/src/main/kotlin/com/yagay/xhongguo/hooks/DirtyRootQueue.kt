package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Bounded, identity-based dirty roots. Never retain a native View or Activity. */
internal class DirtyRootQueue<T:Any>(private val capacity:Int) {
    init { require(capacity>0) }
    private val roots=ArrayList<WeakReference<T>>()
    fun offer(root:T):Boolean {
        roots.removeAll { it.get()==null }
        if(roots.any { it.get()===root })return true
        if(roots.size>=capacity)return false
        roots.add(WeakReference(root))
        return true
    }
    fun take(limit:Int):List<T> {
        val result=ArrayList<T>()
        while(roots.isNotEmpty() && result.size<limit) {
            roots.removeAt(0).get()?.let(result::add)
        }
        return result
    }
    fun isEmpty()=roots.isEmpty()
    fun clear() { roots.clear() }
}
