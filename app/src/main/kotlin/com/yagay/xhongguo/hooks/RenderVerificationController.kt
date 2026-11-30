package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.IdentityHashMap

/** Exact active verification ticket per engine. The renderer frame observer
 * may accelerate one scheduled check when geometry and Surface already passed.
 * No native mutation or new renderer is owned by this scheduler. */
internal class RenderVerificationController(private val main:Handler) {
    private val active=IdentityHashMap<Any,Session>()
    private val watches=IdentityHashMap<View,Session>()
    inner class Session internal constructor(private val engine:Any) {
        private val tasks=EpochTaskGroup(main)
        private var view:View?=null
        var frames=0
            private set
        private var next:(()->Unit)?=null
        private var waiting=false
        fun current()=synchronized(active) { active[engine]===this }
        fun watch(target:View,observe:Boolean) {
            if(view===target && (watches[target]===this)==observe)return
            unwatch()
            view=target
            frames=0
            if(observe)watches[target]=this
        }
        private fun unwatch() {
            view?.let { if(watches[it]===this)watches.remove(it) }
            view=null
        }
        fun schedule(delay:Long,waitForFrame:Boolean,work:()->Unit) {
            if(!current())return
            tasks.cancel();next=work;waiting=waitForFrame
            tasks.postDelayed({
                val task=next
                next=null;waiting=false
                if(current())task?.invoke()
            },delay)
        }
        fun frame() {
            frames++
            val task=next
            if(waiting && frames==1 && task!=null)schedule(0L,false,task)
        }
        fun finish() {
            synchronized(active) { if(active[engine]===this)active.remove(engine) }
            dispose()
        }
        internal fun dispose() {
            tasks.cancel();next=null;waiting=false;unwatch()
        }
    }
    fun begin(engine:Any):Session {
        check(Looper.myLooper()==Looper.getMainLooper())
        cancel(engine)
        return Session(engine).also { synchronized(active) { active[engine]=it } }
    }
    fun cancel(engine:Any) {
        val old=synchronized(active) { active.remove(engine) } ?: return
        if(Looper.myLooper()==Looper.getMainLooper())old.dispose() else main.post { old.dispose() }
    }
    fun watching()=watches.isNotEmpty()
    fun frame(view:View) { watches[view]?.takeIf { it.current() }?.frame() }
}
