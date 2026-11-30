package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Scoped native flag mutation. The baseline is saved before the setter
 * runs: even a setter that changes the flag and throws is recoverable. */
internal class ReversibleSurfaceLease {
    private data class Saved(val ref:WeakReference<Any>,val previous:Boolean)
    private var saved:Saved?=null
    val wrapper get()=saved?.ref?.get()
    fun bind(target:Any,read:(Any)->Boolean,write:(Any,Boolean)->Unit,owns:(Any)->Boolean):Boolean {
        if(wrapper===target)return false
        restore(write,owns)
        if(!owns(target))return false
        val original=read(target)
        saved=Saved(WeakReference(target),original)
        write(target,true)
        return true
    }
    /** Only a successful native observation can replace the baseline. */
    fun updateBaseline(target:Any,value:Boolean) {
        val record=saved ?: return
        if(record.ref.get()===target)saved=record.copy(previous=value)
    }
    fun restore(write:(Any,Boolean)->Unit,owns:(Any)->Boolean) {
        val record=saved ?: return
        val target=record.ref.get()
        if(target!=null && owns(target))write(target,record.previous)
        if(saved===record)saved=null
    }
}
