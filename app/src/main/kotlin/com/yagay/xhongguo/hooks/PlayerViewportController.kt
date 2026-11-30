package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Old native viewport layout compatibility. A restore only touches the
 * exact LayoutParams whose bottom margin was replaced by this feature. */
internal class PlayerViewportController(
    handler:Handler,private val current:()->Activity?,private val pkg:()->String,
    private val enabled:()->Boolean,private val universal:()->Boolean
) {
    private val tasks=EpochTaskGroup(handler)
    private val leases=WeakHashMap<View,LayoutLease<Int>>()
    private val known=WeakHashMap<View,Unit>()
    private val nativeWrite=ThreadLocal<Boolean>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun <T> nativeWrite(mark:Boolean,block:()->T):T {
        if(!mark)return block()
        val prior=nativeWrite.get()
        nativeWrite.set(true)
        return try { block() } finally { if(prior==null)nativeWrite.remove() else nativeWrite.set(prior) }
    }
    fun intercepting()=main() && nativeWrite.get()==true && enabled()
    fun rememberNativeWrite(view:View,bottom:Int) {
        if(!main() || bottom<=0)return
        val lp=view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        known[view]=Unit
        leases[view]=LayoutLease(lp,bottom,0)
    }
    private fun find(root:View?):View? {
        if(root==null)return null
        if(NativeMetadataAccess.extendsType(root.javaClass,"androidx.viewpager2.widget.ViewPager2") ||
            (!universal() && ResourceNameIndex.entry(root) in setOf("kkk","kij","view_pager_container")))return root
        for(child in UiTraversalEngine.childList(root))find(child)?.let { return it }
        return null
    }
    private fun reclaim(root:View?) {
        if(!main() || !enabled())return
        val view=find(root) ?: return
        if(!view.isAttachedToWindow)return
        val lp=view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        known[view]=Unit
        val bottom=lp.bottomMargin
        if(bottom<=0)return
        leases[view]=LayoutLease(lp,bottom,0)
        if(ViewLayoutMutation.heightMargins(view,lp,lp.height,null,0)) {
            LogUtil.info("首页视频底部占位已回收 | pkg="+pkg()+" | id="+ResourceNameIndex.entry(view)+" | "+bottom+"px -> 0")
            LogUtil.incr("feedViewportBottomMarginReclaim")
        }
    }
    fun schedule(root:View?,delays:LongArray) {
        if(!main() || !enabled())return
        val a=current() ?: return
        val owner=WeakReference(a);val view=WeakReference(root)
        tasks.cancel()
        for(delay in delays)tasks.postDelayed({
            val activity=owner.get() ?: return@postDelayed
            if(current()!==activity || activity.isDestroyed || activity.isFinishing || !enabled())return@postDelayed
            reclaim(view.get())
            reconcile()
        },delay)
    }
    fun reconcile() {
        if(!main())return
        if(!enabled()) { restore(false);return }
        for(view in known.keys.toList())if(view.isAttachedToWindow)reclaim(view)
    }
    fun cancel()=tasks.cancel()
    fun restore(clear:Boolean=true) {
        if(!main())return
        tasks.cancel()
        val entries=leases.entries.map { it.key to it.value }
        for((view,lease) in entries) {
            val lp=view.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
            if(lease.matches(lp) && lp.bottomMargin==lease.applied)
                ViewLayoutMutation.heightMargins(view,lp,lp.height,null,lease.original)
        }
        leases.clear()
        if(clear)known.clear()
        if(entries.isNotEmpty())LogUtil.info("首页视频底部占位已恢复 | count="+entries.size)
    }
}
