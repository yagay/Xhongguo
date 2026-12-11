package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import com.yagay.xhongguo.FeatureTrace

/** One-shot pre-draw work; never enters the optional/settled scan scheduler.
 * Coalesces binding events by native window and keeps no strong page references.
 * No permanent drawing hook and no blanket visibility or alpha changes. */
internal class FirstDrawCleanup(
    private val current:()->Activity?,
    private val enabled:()->Boolean,
    private val apply:(Activity,View,View,()->Boolean)->Boolean,
    private val defer:(Activity,List<View>,Boolean)->Unit
) {
    private class Pending(val owner:WeakReference<Activity>,val root:WeakReference<View>,
                          val observer:ViewTreeObserver) {
        val dirty=DirtyRootQueue<View>(24)
        lateinit var listener:ViewTreeObserver.OnPreDrawListener
    }
    private val pending=ArrayList<Pending>()
    private var running=false
    private var lastLayoutRetry=0L
    private var lastPassEnd=0L
    private fun valid(a:Activity)=current()===a && !a.isFinishing && !a.isDestroyed && enabled()
    fun request(view:View?=null,full:Boolean=false) {
        if(Looper.myLooper()!=Looper.getMainLooper() || running || ViewMutationRegistry.isMutating())return
        val owner=current()?.takeIf(::valid) ?: return
        val decor=owner.window.peekDecorView() ?: return
        if(view!=null && !NativeWindowRoots.acceptsHotView(owner,view))return
        // Never scan the entire page inside pre-draw.
        if(full || view==null) { defer(owner,emptyList(),true);return }
        if(UiWorkBudget.fastInteractive() || !FirstDrawPolicy.canStart(SystemClock.uptimeMillis(),lastPassEnd)) {
            defer(owner,listOf(view),false);return
        }
        val root=view.rootView.takeIf { it.isAttachedToWindow } ?: decor
        val observer=root.viewTreeObserver
        if(!observer.isAlive)return
        val obsolete=pending.filter { it.owner.get()!==owner || it.root.get()==null || !it.observer.isAlive }
        obsolete.forEach(::remove)
        val p=pending.firstOrNull { it.root.get()===root && it.observer===observer } ?: run {
            if(pending.size>=2) { defer(owner,listOf(view),false);return }
            val entry=Pending(WeakReference(owner),WeakReference(root),observer)
            entry.listener=ViewTreeObserver.OnPreDrawListener { drain(entry) }
            pending.add(entry)
            observer.addOnPreDrawListener(entry.listener)
            entry
        }
        if(!p.dirty.offer(view) { a,v->UiTraversalEngine.contains(a,v,32) })defer(owner,listOf(view),false)
    }
    private fun remove(p:Pending) {
        pending.remove(p)
        val observer=if(p.observer.isAlive)p.observer else p.root.get()?.viewTreeObserver
        runCatching { observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(p.listener) }
    }
    fun cancel() {
        pending.toList().forEach(::remove)
        lastLayoutRetry=0L
        lastPassEnd=0L
    }
    private fun drain(p:Pending):Boolean {
        remove(p)
        val owner=p.owner.get() ?: return true
        val root=p.root.get() ?: return true
        if(!valid(owner) || !root.isAttachedToWindow || !NativeWindowRoots.acceptsHotView(owner,root))return true
        val dirty=p.dirty.take(24).filter { it.isAttachedToWindow && it.rootView===root }
        if(dirty.isEmpty())return true
        val start=SystemClock.uptimeMillis()
        if(UiWorkBudget.busy() || !FirstDrawPolicy.canStart(start,lastPassEnd)) {
            defer(owner,dirty,false);return true
        }
        val requestedBefore=root.isLayoutRequested
        val remaining=ArrayList<View>()
        var processed=0
        running=true
        try {
            for(v in dirty) {
                if(!valid(owner))break
                if(processed>=FirstDrawPolicy.MAX_EARLY_REGIONS || !FirstDrawPolicy.withinBudget(start,SystemClock.uptimeMillis())) {
                    remaining.add(v);continue
                }
                val done=FeatureFaultGuard.prepare("first-draw-cleanup") {
                    apply(owner,root,v) { valid(owner) && FirstDrawPolicy.withinBudget(start,SystemClock.uptimeMillis()) }
                }==true
                processed++
                if(!done)remaining.add(v)
            }
        } finally { running=false;lastPassEnd=SystemClock.uptimeMillis() }
        if(valid(owner) && remaining.isNotEmpty())defer(owner,remaining,false)
        val elapsed=SystemClock.uptimeMillis()-start
        UiWorkBudget.record("first-draw-cleanup",start)
        FeatureTrace.featureBatched("first-draw-cleanup",FeatureTrace.Stage.OBSERVED,"pre-draw pass","first-draw-cleanup")
        if(elapsed>12L)com.yagay.xhongguo.LogUtil.warn("首次绘制清理耗时 ${elapsed}ms roots=$processed deferred=${remaining.size}")
        // GONE already prevents drawing. If a layout mutation requires a new
        // measure pass, allow one bounded cancellation, never an endless loop.
        val now=SystemClock.uptimeMillis()
        if(valid(owner) && !requestedBefore && root.isLayoutRequested &&
            FirstDrawPolicy.retryLayout(now,lastLayoutRetry,elapsed)) {
            lastLayoutRetry=now
            return false
        }
        return true
    }
}
internal object FirstDrawPolicy {
    const val SOFT_BUDGET_MS=3L
    const val MIN_PASS_INTERVAL_MS=120L
    const val MAX_EARLY_REGIONS=1
    const val MAX_EARLY_LEGACY_NODES=32
    fun canStart(now:Long,lastEnd:Long)=lastEnd==0L || now-lastEnd>=MIN_PASS_INTERVAL_MS
    fun withinBudget(start:Long,now:Long)=now-start<SOFT_BUDGET_MS
    const val MAX_PAGE_NODES=900
    const val MAX_REGION_NODES=180
    fun retryLayout(now:Long,last:Long,elapsed:Long)=elapsed<=12L && (last==0L || now-last>=80L)
    fun withinLimit(count:Int,limit:Int)=count<=limit
}
