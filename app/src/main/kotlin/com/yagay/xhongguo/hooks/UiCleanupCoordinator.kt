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
    private val full:(Activity)->Unit,
    private val dirty:(Activity,List<View>)->Boolean
) {
    private val main=Handler(Looper.getMainLooper())
    private val core=UiCleanupCore<Activity,View>(48)
    private var fullPasses=0L
    private var dirtyPasses=0L
    private var lastReport=0L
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
        core.hint(owner,SystemClock.uptimeMillis());arm()
    }
    fun requestFull()=onOwner { owner->
        core.full(owner,SystemClock.uptimeMillis());arm()
    }
    fun requestDirty(root:View) {
        val ref=WeakReference(root)
        onOwner { owner->
            val view=ref.get() ?: return@onOwner
            core.dirty(owner,view,SystemClock.uptimeMillis(),::covers);arm()
        }
    }
    private fun covers(ancestor:View,child:View):Boolean {
        var cursor:View?=child
        while(cursor!=null) {
            if(cursor===ancestor)return true
            cursor=cursor.parent as? View
        }
        return false
    }
    fun cancel() {
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val owner=WeakReference(current())
            main.post {
                if(current()===owner.get())cancel()
            }
            return
        }
        core.cancel()
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.UI_CLEANUP)
    }
    private fun arm() {
        val next=core.nextAt() ?: return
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
            core.cancel()
            core.full(a,SystemClock.uptimeMillis())
            arm();return
        }
        val pass=core.begin(a,SystemClock.uptimeMillis()) ?: run { arm();return }
        var retry=false
        try {
            if(pass.full) { fullPasses++;full(a) }
            else { dirtyPasses++;retry=dirty(a,pass.roots) }
        } catch(error:Exception) {
            LogUtil.error("UI清理执行失败",error);retry=true
        } catch(error:LinkageError) {
            LogUtil.error("UI清理合同执行失败",error);retry=true
        } finally {
            if(current()===a && valid(a))core.finish(pass,SystemClock.uptimeMillis(),retry)
            else core.retire(pass)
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
