package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.yagay.xhongguo.LogUtil

/** One route arbitrates full and dirty passes. A due full pass covers already
 * queued roots; an imminent full pass takes precedence over duplicating work.
 * No native playback, input or ownership mutation is delayed here. */
internal class UiCleanupCoordinator(
    private val current:()->Activity?,
    private val full:()->Unit,
    private val dirty:(List<View>)->Boolean
) {
    private val main=Handler(Looper.getMainLooper())
    private val roots=DirtyRootQueue<View>(48)
    private var fullAt:Long?=null
    private var dirtyAt:Long?=null
    private var lastFullEnd=0L
    private var fullRunning=false
    private val task=Runnable { drain() }
    fun requestFull() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { requestFull() };return }
        if(fullRunning || fullAt!=null)return
        val now=SystemClock.uptimeMillis()
        fullAt=maxOf(now+100L,lastFullEnd+1000L)
        arm()
    }
    fun requestDirty(root:View) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { requestDirty(root) };return }
        // Structural add/bind callbacks can occur synchronously during a pass.
        // Preserve them for the next bounded pass rather than dropping them.
        if(ViewMutationRegistry.isMutating())return
        if(!roots.offer(root,::covers)) {
            roots.clear()
            dirtyAt=null
            if(fullRunning)fullAt=SystemClock.uptimeMillis()+1000L else requestFull()
            return
        }
        if(dirtyAt==null)dirtyAt=SystemClock.uptimeMillis()+80L
        arm()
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
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { cancel() };return }
        fullAt=null;dirtyAt=null;roots.clear()
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.UI_CLEANUP)
    }
    private fun arm() {
        val now=SystemClock.uptimeMillis()
        val next=UiCleanupTiming.nextAt(fullAt,dirtyAt) ?: return
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.UI_CLEANUP,(next-now).coerceAtLeast(0L),task)
    }
    private fun drain() {
        val a=current()
        if(a==null || a.isFinishing || a.isDestroyed || !a.hasWindowFocus()) {
            cancel();return
        }
        val now=SystemClock.uptimeMillis()
        val next=UiCleanupTiming.nextAt(fullAt,dirtyAt)
        if(next==null)return
        if(now<next) { arm();return }
        val fullDeadline=fullAt
        if(fullDeadline!=null && now>=fullDeadline) {
            fullAt=null;dirtyAt=null;roots.clear()
            fullRunning=true
            try { full() }
            finally { lastFullEnd=SystemClock.uptimeMillis();fullRunning=false;arm() }
            return
        }
        dirtyAt=null
        try {
            if(dirty(roots.take(4)))requestFull()
        } catch(e:Exception) {
            LogUtil.error("dirty cleanup failed; requesting full reconciliation",e)
            requestFull()
        } finally {
            if(!roots.isEmpty())dirtyAt=SystemClock.uptimeMillis()+32L
            arm()
        }
    }
}
internal object UiCleanupTiming {
    fun nextAt(full:Long?,dirty:Long?):Long?=when {
        full==null->dirty
        dirty==null->full
        full<=dirty+120L->full
        else->dirty
    }
}
