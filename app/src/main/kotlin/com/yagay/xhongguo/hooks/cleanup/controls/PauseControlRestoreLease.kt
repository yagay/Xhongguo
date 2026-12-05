package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View

/** Temporary reveal of native controls during pause. Never overrides independent
 * visibility claims. Restore only fields still equal to the applied value. */
internal class PauseControlRestoreLease {
    private data class State(val visibility:Int)
    private val propertyOwner="pause-reveal"
    private val states=PauseControlRestoreCore<View,State>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun reveal(view:View?) {
        if(!main() || view==null || ViewMutationRegistry.owns(view))return
        runCatching {
            val revision=states.reveal(view) { State(view.visibility) }
            fun writable()=states.valid(view,revision) && !ViewMutationRegistry.owns(view)
            ViewMutationRegistry.mutate {
                if(writable())view.visibility=View.VISIBLE
                if(writable())ViewMutationRegistry.claimAlpha(view,propertyOwner,1f)
                if(writable())ViewMutationRegistry.claimTranslationX(view,propertyOwner,0f)
                if(writable())ViewMutationRegistry.claimTranslationY(view,propertyOwner,0f)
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
                fun writable()=states.valid(view,revision)
                if(writable() && !ViewMutationRegistry.owns(view) && view.visibility==View.VISIBLE)view.visibility=state.visibility
                if(writable())ViewMutationRegistry.releaseAlpha(view,propertyOwner)
                if(writable())ViewMutationRegistry.releaseTranslationX(view,propertyOwner)
                if(writable())ViewMutationRegistry.releaseTranslationY(view,propertyOwner)
            }
            if(states.valid(view,revision))view.requestLayout()
            if(states.complete(view,revision))restored++
        }
        return restored
    }
}
