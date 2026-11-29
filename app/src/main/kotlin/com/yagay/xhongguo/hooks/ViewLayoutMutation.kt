package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup

/** Ordinary UI layout changes only. Do not use for native renderer transfers.
 * The calling owner retains its original, recycler-bound restore snapshot. */
internal object ViewLayoutMutation {
    fun heightMargins(view:View,params:ViewGroup.LayoutParams,height:Int,top:Int?,bottom:Int?):Boolean {
        if(view.layoutParams!==params)return false
        var changed=params.height!=height
        params.height=height
        if(params is ViewGroup.MarginLayoutParams) {
            if(top!=null && params.topMargin!=top) { params.topMargin=top;changed=true }
            if(bottom!=null && params.bottomMargin!=bottom) { params.bottomMargin=bottom;changed=true }
        }
        if(changed)view.layoutParams=params
        return changed
    }
    /** A View.setVisibility/setLayoutParams change already requests layout.
     * Use only for other structural writes which do not request it. */
    fun ensureLayout(view:View,changed:Boolean) {
        if(changed && !view.isLayoutRequested)view.requestLayout()
    }
}
