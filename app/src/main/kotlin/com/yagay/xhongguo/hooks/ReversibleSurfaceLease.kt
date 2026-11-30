package com.yagay.xhongguo.hooks

/** One wrapper flag lease. Restore the previous still-owned wrapper before
 * rebinding; a failed restoration retains the record for a later retry. */
internal class ReversibleSurfaceLease {
    private data class Saved(val wrapper:Any,val previous:Boolean)
    private var saved:Saved?=null
    val wrapper get()=saved?.wrapper
    fun bind(target:Any,read:(Any)->Boolean,write:(Any,Boolean)->Unit,owns:(Any)->Boolean):Boolean {
        if(saved?.wrapper===target)return false
        restore(write,owns)
        if(!owns(target))return false
        val original=read(target)
        write(target,true)
        saved=Saved(target,original)
        return true
    }
    fun restore(write:(Any,Boolean)->Unit,owns:(Any)->Boolean) {
        val record=saved ?: return
        if(owns(record.wrapper))write(record.wrapper,record.previous)
        saved=null
    }
}
