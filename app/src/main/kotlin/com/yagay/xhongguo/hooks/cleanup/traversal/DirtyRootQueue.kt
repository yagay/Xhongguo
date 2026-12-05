package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Bounded, identity-based dirty roots. Never retain a native View or Activity. */
internal class DirtyRootQueue<T:Any>(private val capacity:Int) {
    init { require(capacity>0) }
    private val roots=ArrayList<WeakReference<T>>()
    fun offer(root:T,covers:(T,T)->Boolean={a,b->a===b}):Boolean {
        roots.removeAll { it.get()==null }
        if(roots.any { it.get()?.let { existing->covers(existing,root) }==true })return true
        roots.removeAll { it.get()?.let { existing->covers(root,existing) }==true }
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
