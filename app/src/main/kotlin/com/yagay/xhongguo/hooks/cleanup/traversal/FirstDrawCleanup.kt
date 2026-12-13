package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil

/** Mandatory bounded native-region cleanup, independent of optional playback
 * work. No global drawing hook, whole-window visibility change or busy gate. */
internal class FirstDrawCleanup(
    private val current:()->Activity?,
    private val enabled:()->Boolean,
    private val discover:(Activity,View)->List<View>,
    private val apply:(Activity,View,View,()->Boolean)->Boolean,
    private val defer:(Activity,List<View>,Boolean)->Unit
) {
    private class Pending(val owner:WeakReference<Activity>,val root:WeakReference<View>,
                          val observer:ViewTreeObserver) {
        val dirty=DirtyRootQueue<View>(24)
        var seed=false
        var continuation=false
        lateinit var listener:ViewTreeObserver.OnPreDrawListener
    }
    private val pending=ArrayList<Pending>()
    private var running=false
    private var lastLayoutRetry=0L
    private var lastReport=0L
    private fun valid(a:Activity)=current()===a && !a.isFinishing && !a.isDestroyed && enabled() &&
        !MessagePageBoundary.protected(a)
    fun request(view:View?=null,full:Boolean=false) {
        if(Looper.myLooper()!=Looper.getMainLooper() || running || ViewMutationRegistry.isMutating())return
        val owner=current()?.takeIf(::valid) ?:return
        val decor=owner.window.peekDecorView() ?:return
        if(view!=null && !NativeWindowRoots.acceptsHotView(owner,view))return
        // Full reconciliation remains optional. Seed only confirmed, bounded
        // native regions at the actual first draw of the destination window.
        if(full || view==null)defer(owner,emptyList(),true)
        val root=view?.rootView?.takeIf { it.isAttachedToWindow } ?:decor
        val p=entry(owner,root) ?:run {
            if(view!=null)defer(owner,listOf(view),false)
            return
        }
        if(full || view==null)p.seed=true
        if(view!=null && !p.dirty.offer(view))defer(owner,listOf(view),false)
    }
    private fun entry(owner:Activity,root:View):Pending? {
        val observer=root.viewTreeObserver
        if(!observer.isAlive)return null
        pending.filter { it.owner.get()!==owner || it.root.get()==null || !it.observer.isAlive }.toList().forEach(::remove)
        pending.firstOrNull { it.root.get()===root && it.observer===observer }?.let { return it }
        if(pending.size>=3)return null
        val p=Pending(WeakReference(owner),WeakReference(root),observer)
        p.listener=ViewTreeObserver.OnPreDrawListener { drain(p) }
        pending.add(p)
        observer.addOnPreDrawListener(p.listener)
        return p
    }
    private fun remove(p:Pending) {
        pending.remove(p)
        val observer=if(p.observer.isAlive)p.observer else p.root.get()?.viewTreeObserver
        runCatching { observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(p.listener) }
    }
    fun cancel() {
        pending.toList().forEach(::remove)
        lastLayoutRetry=0L
    }
    private fun drain(p:Pending):Boolean {
        remove(p)
        val owner=p.owner.get() ?:return true
        val root=p.root.get() ?:return true
        if(!valid(owner) || !root.isAttachedToWindow || !NativeWindowRoots.acceptsHotView(owner,root))return true
        val start=SystemClock.uptimeMillis()
        val dirty=p.dirty.take(24).toMutableList()
        if(p.seed) {
            val seeded=FeatureFaultGuard.prepare("first-draw-seed") { discover(owner,root) }.orEmpty()
            for(v in seeded)if(dirty.none { it===v } && dirty.size<24)dirty.add(v)
        }
        val targets=dirty.filter { it.isAttachedToWindow && it.rootView===root }
        if(targets.isEmpty())return true
        val requestedBefore=root.isLayoutRequested
        val incomplete=ArrayList<View>()
        val remaining=ArrayList<View>()
        var processed=0
        val applyStart=SystemClock.uptimeMillis()
        running=true
        try {
            for(v in targets) {
                if(!valid(owner))break
                if(!FirstDrawPolicy.canProcess(processed,applyStart,SystemClock.uptimeMillis())) {
                    remaining.add(v);continue
                }
                val done=FeatureFaultGuard.prepare("first-draw-cleanup") {
                    apply(owner,root,v) { valid(owner) && FirstDrawPolicy.withinBudget(applyStart,SystemClock.uptimeMillis()) }
                }==true
                processed++
                if(!done)incomplete.add(v)
            }
        } finally { running=false }
        if(!valid(owner))return true
        if(incomplete.isNotEmpty())defer(owner,incomplete,false)
        val elapsed=SystemClock.uptimeMillis()-start
        var hold=false
        // One extra draw only for untouched, proven regions. Failed
        // recognition is never a reason to repeatedly block the window.
        if(remaining.isNotEmpty() && FirstDrawPolicy.retryRemaining(p.continuation,elapsed)) {
            val next=entry(owner,root)
            if(next!=null) {
                next.continuation=true
                remaining.forEach { if(!next.dirty.offer(it))defer(owner,listOf(it),false) }
                hold=true
            }
        }
        if(!hold && remaining.isNotEmpty())defer(owner,remaining,false)
        val now=SystemClock.uptimeMillis()
        UiWorkBudget.record("first-draw-cleanup",start)
        if(p.seed || elapsed>12L || (remaining.isNotEmpty() && now-lastReport>=2000L)) {
            lastReport=now
            LogUtil.info("首帧独立清理 seed="+p.seed+" processed="+processed+" incomplete="+incomplete.size+
                " remaining="+remaining.size+" retry="+hold+" elapsed="+elapsed+"ms")
        }
        FeatureTrace.featureBatched("first-draw-cleanup",FeatureTrace.Stage.OBSERVED,"independent pre-draw regions="+processed,"first-draw-cleanup")
        if(hold) { root.postInvalidateOnAnimation();return false }
        if(!p.continuation && !requestedBefore && root.isLayoutRequested &&
            FirstDrawPolicy.retryLayout(now,lastLayoutRetry,elapsed)) {
            lastLayoutRetry=now
            return false
        }
        return true
    }
}
internal object FirstDrawPolicy {
    const val SOFT_BUDGET_MS=8L
    const val MAX_EARLY_REGIONS=8
    const val MAX_EARLY_LEGACY_NODES=64
    const val MAX_PAGE_NODES=900
    const val MAX_REGION_NODES=180
    fun withinBudget(start:Long,now:Long)=now-start<SOFT_BUDGET_MS
    fun canProcess(processed:Int,start:Long,now:Long)=processed<MAX_EARLY_REGIONS &&
        (processed==0 || withinBudget(start,now))
    fun retryRemaining(continuation:Boolean,elapsed:Long)=!continuation && elapsed<=20L
    fun retryLayout(now:Long,last:Long,elapsed:Long)=elapsed<=12L && (last==0L || now-last>=80L)
    fun withinLimit(count:Int,limit:Int)=count<=limit
}
