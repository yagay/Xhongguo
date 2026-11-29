package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup

/** Ordinary UI layout changes only. Do not use for native renderer transfers.
 * The calling owner retains its original, recycler-bound restore snapshot. */
/** The original baseline is valid only for the same native LayoutParams.
 * For partial native changes, merge field by field rather than forgetting
 * the unaffected original values. */
internal class LayoutLease<T>(params:ViewGroup.LayoutParams,val original:T,val applied:T) {
    private val params=java.lang.ref.WeakReference(params)
    fun matches(current:ViewGroup.LayoutParams)=params.get()===current
    fun baseline(current:ViewGroup.LayoutParams,now:T,merge:(T,T,T)->T):T=
        if(matches(current))merge(now,original,applied) else now
}
internal object ViewLayoutMutation {
    fun <P:ViewGroup.LayoutParams> update(view:View,params:P,write:(P)->Boolean):Boolean {
        if(view.layoutParams!==params)return false
        val changed=write(params)
        if(changed)view.layoutParams=params
        return changed
    }
    fun heightMargins(view:View,params:ViewGroup.LayoutParams,height:Int,top:Int?,bottom:Int?):Boolean {
        return update(view,params) { p->
            var changed=p.height!=height
            p.height=height
            if(p is ViewGroup.MarginLayoutParams) {
                if(top!=null && p.topMargin!=top) { p.topMargin=top;changed=true }
                if(bottom!=null && p.bottomMargin!=bottom) { p.bottomMargin=bottom;changed=true }
            }
            changed
        }
    }
    /** A View.setVisibility/setLayoutParams change already requests layout.
     * Use only for other structural writes which do not request it. */
    fun ensureLayout(view:View,changed:Boolean) {
        if(changed && !view.isLayoutRequested)view.requestLayout()
    }
}
