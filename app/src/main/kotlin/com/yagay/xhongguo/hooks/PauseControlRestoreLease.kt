package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View

/** Temporary reveal of native controls during pause. Never overrides independent
 * visibility claims. Restore only fields still equal to the applied value. */
internal class PauseControlRestoreLease {
    private data class State(val visibility:Int,val alpha:Float,val x:Float,val y:Float)
    private val states=WeakIdentityStore<View,State>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun reveal(view:View?) {
        if(!main() || view==null || ViewMutationRegistry.owns(view))return
        runCatching {
            if(!states.containsKey(view))states[view]=State(view.visibility,view.alpha,view.translationX,view.translationY)
            ViewMutationRegistry.mutate {
                if(!ViewMutationRegistry.owns(view))view.visibility=View.VISIBLE
                view.alpha=1f
                view.translationX=0f
                view.translationY=0f
            }
            view.requestLayout()
        }
    }
    fun restore():Int {
        if(!main())return 0
        val snapshot=states.snapshot()
        var restored=0
        for((view,state) in snapshot)runCatching {
            ViewMutationRegistry.mutate {
                if(!ViewMutationRegistry.owns(view) && view.visibility==View.VISIBLE)view.visibility=state.visibility
                if(view.alpha==1f)view.alpha=state.alpha
                if(view.translationX==0f)view.translationX=state.x
                if(view.translationY==0f)view.translationY=state.y
            }
            view.requestLayout()
            states.remove(view)
            restored++
        }
        return restored
    }
}
