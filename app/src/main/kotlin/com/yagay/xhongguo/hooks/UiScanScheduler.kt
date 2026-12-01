package com.yagay.xhongguo.hooks

import android.os.Handler
import android.view.ViewTreeObserver
import android.app.Activity
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Event-coalesced UI scanning, active only on the current visible activity. */
internal class UiScanScheduler(private val handler: Handler,
    private val enabled: () -> Boolean, private val scan: () -> Unit,
    private val scanFocusedPopup: () -> Unit = {}) {
    private var activity = WeakReference<Activity>(null)
    private var observer: ViewTreeObserver? = null
    private var pending = false
    private var running = false
    private var lastScan=0L
    private val task=Runnable { runScan() }
    private fun runScan() {
        pending = false
        val a = activity.get()
        if (!running || a == null || a.isDestroyed || a.isFinishing ||
            !enabled()) return
        val wait=maxOf(UiWorkBudget.optionalDelay(),(lastScan+850L-android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
        if(wait>0L) { pending=true;RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.DIRTY_LAYOUT,wait,task);return }
        lastScan=android.os.SystemClock.uptimeMillis()
        try { if (a.hasWindowFocus()) scan() else scanFocusedPopup() }
        finally { UiWorkBudget.record("ui-dirty-hint",lastScan) }
    }
    // Keep a conservative watchdog only for lost layout observers or
    // focused popups. Normal attached roots are entirely event-driven.
    private val fallback = object : Runnable {
        override fun run() {
            if (!running) return
            val a=activity.get()
            if(a==null || a.isDestroyed || a.isFinishing) { stop();return }
            if(!enabled())return
            if(observer?.isAlive!=true || !a.hasWindowFocus())request()
            if(observer?.isAlive!=true) {
                observer=a.window.decorView.viewTreeObserver
                observer?.takeIf { it.isAlive }?.addOnGlobalLayoutListener(listener)
            }
            armWatchdog()
        }
    }
    private fun armWatchdog() {
        if(running && enabled() && !RuntimeWorkScheduler.pending(RuntimeWorkScheduler.Route.UI_WATCHDOG))
            RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.UI_WATCHDOG,2000L,fallback)
    }
    private val listener = ViewTreeObserver.OnGlobalLayoutListener { request() }
    fun start(a: Activity?) {
        if(running && activity.get()===a && observer?.isAlive==true) {
            request()
            armWatchdog()
            return
        }
        stop()
        if (a == null || a.isDestroyed || a.isFinishing) return
        running = true
        lastScan=0L
        activity = WeakReference(a)
        observer = a.window.decorView.viewTreeObserver
        observer?.takeIf { it.isAlive }?.addOnGlobalLayoutListener(listener)
        request()
        armWatchdog()
    }
    fun request() {
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) {
            handler.post { request() };return
        }
        if(!running)return
        if(!enabled()) {
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.UI_WATCHDOG)
            if(pending)RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.DIRTY_LAYOUT)
            pending=false
            return
        }
        armWatchdog()
        val a=activity.get() ?: return
        if(a.isDestroyed || a.isFinishing)return
        // Foreground layout is only a hint. Full/dirty cooldown is owned by
        // UiCleanupCoordinator; do not queue a second delayed full-scan hint.
        if(a.hasWindowFocus()) { scan();return }
        if(pending)return
        pending=true
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.DIRTY_LAYOUT,250L,task)
    }
    fun stop() {
        running = false
        pending = false
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.DIRTY_LAYOUT)
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.UI_WATCHDOG)
        runCatching { observer?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener) }
        observer = null
        activity.clear()
    }
}
