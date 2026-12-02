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
/** A restore keeps its lease if a native setter throws. Reentrant replacement
 * is never removed by completion of the older restore. */
internal class ViewLayoutLeaseStore<T>(private val schedule:((()->Unit)->Unit)?=null) {
    private val records=WeakIdentityStore<View,LayoutLease<T>>()
    private val pending=WeakIdentityStore<View,LayoutLease<T>>()
    operator fun get(view:View)=records[view]
    operator fun set(view:View,lease:LayoutLease<T>) { pending.remove(view);records[view]=lease }
    fun keys()=records.keys()
    fun snapshot()=records.snapshot()
    fun isNotEmpty()=records.isNotEmpty()
    fun restore(view:View,apply:(LayoutLease<T>)->Unit):Boolean {
        val lease=records[view] ?: return false
        try { apply(lease) }
        catch(error:Exception) { retry(view,lease,apply);throw error }
        catch(error:LinkageError) { retry(view,lease,apply);throw error }
        pending.removeIfSame(view,lease)
        return records.removeIfSame(view,lease)
    }
    private fun retry(view:View,lease:LayoutLease<T>,apply:(LayoutLease<T>)->Unit) {
        val post=schedule ?: return
        if(records[view]!==lease || pending[view]===lease)return
        pending[view]=lease
        val ref=java.lang.ref.WeakReference(view)
        fun attempt(remaining:Int) {
            post {
                val target=ref.get()
                if(target!=null && pending[target]===lease && records[target]===lease) {
                    val success=try { apply(lease);true } catch(_:Exception) { false } catch(_:LinkageError) { false }
                    if(success) {
                        records.removeIfSame(target,lease);pending.removeIfSame(target,lease)
                    } else if(remaining>1)attempt(remaining-1)
                    else pending.removeIfSame(target,lease)
                }
            }
        }
        attempt(3)
    }
}
internal object ViewLayoutMutation {
    private val retryHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun scheduleRestore(work:()->Unit) { retryHandler.postDelayed({work()},100L) }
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
