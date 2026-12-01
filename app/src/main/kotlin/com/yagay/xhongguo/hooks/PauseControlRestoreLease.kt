package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View

/** Temporary reveal of native controls during pause. Never overrides independent
 * visibility claims. Restore only fields still equal to the applied value. */
internal class PauseControlRestoreLease {
    private data class State(val visibility:Int,val alpha:Float,val x:Float,val y:Float)
    private val states=PauseControlRestoreCore<View,State>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun reveal(view:View?) {
        if(!main() || view==null || ViewMutationRegistry.owns(view))return
        runCatching {
            val revision=states.reveal(view) { State(view.visibility,view.alpha,view.translationX,view.translationY) }
            fun writable()=states.valid(view,revision) && !ViewMutationRegistry.owns(view)
            ViewMutationRegistry.mutate {
                if(writable())view.visibility=View.VISIBLE
                if(writable())view.alpha=1f
                if(writable())view.translationX=0f
                if(writable())view.translationY=0f
            }
            if(writable())view.requestLayout()
        }
    }
    fun restore():Int {
        if(!main())return 0
        val snapshot=states.snapshot()
        var restored=0
        for((view,revision) in snapshot)runCatching {
            if(!states.valid(view,revision))return@runCatching
            val state=revision.baseline
            ViewMutationRegistry.mutate {
                if(!ViewMutationRegistry.owns(view) && view.visibility==View.VISIBLE)view.visibility=state.visibility
                if(states.valid(view,revision) && view.alpha==1f)view.alpha=state.alpha
                if(states.valid(view,revision) && view.translationX==0f)view.translationX=state.x
                if(states.valid(view,revision) && view.translationY==0f)view.translationY=state.y
            }
            if(states.valid(view,revision))view.requestLayout()
            if(states.complete(view,revision))restored++
        }
        return restored
    }
}
