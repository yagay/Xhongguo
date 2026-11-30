package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.IdentityHashMap

/** Exact active verification ticket per engine. The renderer frame observer
 * may accelerate one scheduled check when geometry and Surface already passed.
 * No native mutation or new renderer is owned by this scheduler. */
internal class RenderVerificationController(private val main:Handler) {
    class FrameSource(private val listener:Any,private val surface:Any) {
        fun matches(candidateListener:Any,candidateSurface:Any)=listener===candidateListener && surface===candidateSurface
        fun same(other:FrameSource?)=other?.matches(listener,surface)==true
    }
    private val active=IdentityHashMap<Any,Session>()
    private val watches=IdentityHashMap<View,Session>()
    inner class Session internal constructor(private val engine:Any) {
        private val tasks=EpochTaskGroup(main)
        private var view:View?=null
        private var source:FrameSource?=null
        var frames=0
            private set
        private var next:(()->Unit)?=null
        private var waiting=false
        fun current()=synchronized(active) { active[engine]===this }
        fun watch(target:View,observe:FrameSource?) {
            val unchanged=if(observe==null)source==null else observe.same(source) && watches[target]===this
            if(view===target && unchanged)return
            unwatch()
            view=target
            source=observe
            frames=0
            if(observe!=null)watches[target]=this
        }
        private fun unwatch() {
            view?.let { if(watches[it]===this)watches.remove(it) }
            view=null
            source=null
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
        fun frame(listener:Any,surface:Any) {
            if(source?.matches(listener,surface)!=true)return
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
    fun frame(view:View,listener:Any,surface:Any) { watches[view]?.takeIf { it.current() }?.frame(listener,surface) }
}
