package com.yagay.xhongguo.hooks
import android.view.View

/** Source evidence is separate from the shared registry's visibility lease. */
internal class LegacyVideoMaskController(private val visibility:LegacyVisibilityOwners) {
    private val holderMasks=java.util.WeakHashMap<View,Boolean>()
    fun known(view:View)=visibility.owns(view,LegacyVisibilityRole.MASK)
    fun hide(view:View,holder:Boolean) {
        if(holder)synchronized(holderMasks) { holderMasks[view]=true }
        visibility.hide(view,LegacyVisibilityRole.MASK,View.INVISIBLE)
    }
    fun restoreHolder(view:View):Boolean {
        if(synchronized(holderMasks) { holderMasks.remove(view) }!=true)return false
        return visibility.restore(view,LegacyVisibilityRole.MASK)
    }
    fun clearEvidence() { synchronized(holderMasks) { holderMasks.clear() } }
}
