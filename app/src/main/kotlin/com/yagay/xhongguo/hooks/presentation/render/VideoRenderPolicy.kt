package com.yagay.xhongguo.hooks

/** Pure geometry checks; avoid accepting a tiny renderer just because
 * its surface is valid. Normalize baseline coverage for orientation changes. */
internal object VideoRenderPolicy {
    fun sameHost(oldW:Int,oldH:Int,w:Int,h:Int)=oldW>0 && oldH>0 &&
        kotlin.math.abs(w-oldW)<=4 && kotlin.math.abs(h-oldH)<=4
    fun staleSmall(w:Int,h:Int,hostW:Int,hostH:Int)=w>0 && h>0 && hostW>0 && hostH>0 &&
        w.toLong()*100<hostW.toLong()*65 && h.toLong()*100<hostH.toLong()*65
    fun coverage(w:Int,h:Int,hostW:Int,hostH:Int,oldW:Int,oldH:Int,oldHostW:Int,oldHostH:Int):Boolean {
        if(minOf(w,h,hostW,hostH)<=0)return false
        if(minOf(oldW,oldH,oldHostW,oldHostH)<=0)return !staleSmall(w,h,hostW,hostH)
        val oldCoverage=minOf(1.0,oldW.toDouble()/oldHostW)*minOf(1.0,oldH.toDouble()/oldHostH)
        val current=minOf(1.0,w.toDouble()/hostW)*minOf(1.0,h.toDouble()/hostH)
        if(sameHost(oldHostW,oldHostH,hostW,hostH))return current>=oldCoverage*.64
        // Aspect changes may legitimately letterbox. Reject only a renderer
        // that is small along both axes, not one filling a single axis.
        return !staleSmall(w,h,hostW,hostH)
    }
}
