package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** A tap can reach touch, View click and native selection in the same dispatch. */
internal class NativeTabSignals<T:Any> {
    enum class Source { TOUCH, CLICK, NATIVE }

    private class Dispatch<T:Any>(owner:T,val tab:String,val at:Long,source:Source) {
        val owner=WeakReference(owner)
        val sources=mutableSetOf(source)
    }
    private var last:Dispatch<T>?=null

    fun shouldDispatch(owner:T,tab:String,at:Long,source:Source):Boolean {
        val previous=last
        if(previous!=null && previous.owner.get()===owner && previous.tab==tab &&
            at-previous.at in 0L..350L && previous.sources.add(source))return false
        last=Dispatch(owner,tab,at,source)
        return true
    }
}
