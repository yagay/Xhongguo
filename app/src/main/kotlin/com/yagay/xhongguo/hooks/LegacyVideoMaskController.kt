package com.yagay.xhongguo.hooks
import android.view.View

/** Source evidence is separate from the shared registry's visibility lease. */
internal class LegacyVideoMaskController(private val visibility:LegacyVisibilityOwners) {
    private val holderMasks=WeakIdentityStore<View,Boolean>()
    fun known(view:View)=visibility.owns(view,LegacyVisibilityRole.MASK)
    fun hide(view:View,holder:Boolean) {
        if(holder)synchronized(holderMasks) { holderMasks[view]=true }
        visibility.hide(view,LegacyVisibilityRole.MASK,View.INVISIBLE)
    }
    fun restoreHolder(view:View):Boolean {
        if(holderMasks[view]!=true)return false
        val restored=visibility.restore(view,LegacyVisibilityRole.MASK)
        if(restored || !visibility.owns(view,LegacyVisibilityRole.MASK))holderMasks.remove(view)
        return restored
    }
    fun clearEvidence() { synchronized(holderMasks) { holderMasks.clear() } }
}
