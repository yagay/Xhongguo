package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference

/** Native feed viewport layout. A restore only touches the
 * exact LayoutParams whose bottom margin was replaced by this feature. */
internal class PlayerViewportController(
    handler:Handler,private val current:()->Activity?,private val pkg:()->String,
    private val enabled:()->Boolean
) {
    private val tasks=EpochTaskGroup(handler)
    private val leases=ViewLayoutLeaseStore<Int>(ViewLayoutMutation::scheduleRestore)
    private val known=WeakIdentityStore<View,WeakReference<Activity>>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun find(root:View?):View? {
        if(root==null)return null
        if(NativeMetadataAccess.extendsType(root.javaClass,"androidx.viewpager2.widget.ViewPager2"))return root
        for(child in UiTraversalEngine.childList(root))find(child)?.let { return it }
        return null
    }
    private fun reclaim(root:View?,owner:Activity) {
        if(!main() || !enabled() || current()!==owner || root==null || !NativeWindowRoots.acceptsHotView(owner,root))return
        val view=find(root) ?: return
        if(!view.isAttachedToWindow || !NativeWindowRoots.acceptsHotView(owner,view))return
        val lp=view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        known[view]=WeakReference(owner)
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
            reclaim(view.get(),activity)
            reconcile()
        },delay)
    }
    fun reconcile() {
        if(!main())return
        if(!enabled()) { restore(false);return }
        val owner=current() ?: return
        for((view,record) in known.snapshot())if(record.get()===owner && view.isAttachedToWindow)reclaim(view,owner)
    }
    fun cancel()=tasks.cancel()
    fun restore(clear:Boolean=true) {
        if(!main())return
        tasks.cancel()
        val entries=leases.snapshot()
        for((view,_) in entries)runCatching {
            leases.restore(view) { lease->
                val lp=view.layoutParams as? ViewGroup.MarginLayoutParams ?: return@restore
                if(lease.matches(lp) && lp.bottomMargin==lease.applied)
                    ViewLayoutMutation.heightMargins(view,lp,lp.height,null,lease.original)
            }
        }.onFailure { LogUtil.warn("viewport restore pending "+it.javaClass.simpleName) }
        if(clear)known.clear()
        if(entries.isNotEmpty())LogUtil.info("首页视频底部占位已恢复 | count="+entries.size)
    }
}
