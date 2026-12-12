package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference

/** Android port for owner-scoped full/dirty reconciliation. */
internal class UiCleanupCoordinator(
    private val current:()->Activity?,
    private val full:(Activity)->Boolean,
    private val dirty:(Activity,List<View>)->Boolean,
    private val eventDriven:(Activity)->Boolean={false},
    private val resetFull:()->Unit={}
) {
    private val main=Handler(Looper.getMainLooper())
    private val core=UiCleanupCore<Activity,View>(48)
    private var fullPasses=0L
    private var dirtyPasses=0L
    private var lastReport=0L
    private var continuing:UiCleanupCore.Pass<View>?=null
    private var continuingOwner=WeakReference<Activity>(null)
    private var layoutOwner=WeakReference<Activity>(null)
    private var layoutGeneration=-1L
    private val task=Runnable { drain() }
    private fun valid(a:Activity)=!a.isFinishing && !a.isDestroyed
    private fun onOwner(block:(Activity)->Unit) {
        val a=current()?.takeIf(::valid) ?: return
        if(Looper.myLooper()==Looper.getMainLooper()) {
            if(current()===a)block(a)
        } else {
            val ref=WeakReference(a)
            main.post {
                val owner=ref.get()
                if(owner!=null && current()===owner && valid(owner))block(owner)
            }
        }
    }
    fun requestLayoutHint()=onOwner { owner->
        val playing=eventDriven(owner)
        val generation=NativePlaybackSession.generation()
        if(playing && (layoutOwner.get()!==owner || layoutGeneration!=generation)) {
            layoutOwner=WeakReference(owner);layoutGeneration=generation
            core.full(owner,SystemClock.uptimeMillis())
        } else core.hint(owner,SystemClock.uptimeMillis(),playing)
        arm()
    }
    fun requestFull()=onOwner { owner->
        core.full(owner,SystemClock.uptimeMillis());arm()
    }
    fun requestDirty(root:View) {
        val ref=WeakReference(root)
        onOwner { owner->
            val view=ref.get() ?: return@onOwner
            core.dirty(owner,view,SystemClock.uptimeMillis(),eventDriven(owner),::covers);arm()
        }
    }
    private fun covers(ancestor:View,child:View)=UiTraversalEngine.contains(ancestor,child)
    fun cancel() {
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val owner=WeakReference(current())
            main.post {
                if(current()===owner.get())cancel()
            }
            return
        }
        core.cancel()
        continuing=null;continuingOwner.clear();layoutOwner.clear();layoutGeneration=-1L;resetFull()
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.UI_CLEANUP)
    }
    private fun arm() {
        val next=if(continuing!=null)SystemClock.uptimeMillis()+16L else core.nextAt() ?: return
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.UI_CLEANUP,
            (next-SystemClock.uptimeMillis()).coerceAtLeast(0L),task)
    }
    private fun report() {
        val now=SystemClock.uptimeMillis()
        if(now-lastReport>=15000L) {
            lastReport=now
            LogUtil.info("UI清理调度 full=$fullPasses dirty=$dirtyPasses")
        }
    }
    private fun drain() {
        val a=current()
        if(a==null || !valid(a) || !a.hasWindowFocus()) { cancel();return }
        if(!core.owns(a)) {
            continuing=null;continuingOwner.clear();resetFull()
            core.cancel()
            core.full(a,SystemClock.uptimeMillis())
            arm();return
        }
        if(continuing!=null && continuingOwner.get()!==a) { continuing=null;continuingOwner.clear();resetFull() }
        val resumed=continuing
        val pass=resumed ?: core.begin(a,SystemClock.uptimeMillis(),eventDriven(a)) ?: run { arm();return }
        var retry=false
        var done=true
        try {
            if(pass.full) {
                if(resumed==null)fullPasses++
                done=full(a)
            } else { dirtyPasses++;retry=dirty(a,pass.roots) }
        } catch(error:Exception) {
            LogUtil.error("UI清理执行失败",error);retry=true
        } catch(error:LinkageError) {
            LogUtil.error("UI清理合同执行失败",error);retry=true
        } finally {
            if(current()===a && valid(a) && core.owns(a)) {
                if(!done && !retry) { continuing=pass;continuingOwner=WeakReference(a) }
                else {
                    continuing=null;continuingOwner.clear()
                    core.finish(pass,SystemClock.uptimeMillis(),retry,eventDriven(a))
                }
            } else {
                continuing=null;continuingOwner.clear();resetFull();core.retire(pass)
            }
            report();arm()
        }
    }
}
internal object UiCleanupTiming {
    fun layoutDeadline(now:Long,lastFullEnd:Long)=maxOf(now+100L,lastFullEnd+1600L)
    fun nextAt(full:Long?,dirty:Long?):Long?=when {
        full==null->dirty
        dirty==null->full
        full<=dirty+120L->full
        else->dirty
    }
}
