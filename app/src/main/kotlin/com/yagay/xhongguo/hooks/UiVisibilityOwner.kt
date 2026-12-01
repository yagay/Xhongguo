package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View

/** Lightweight feature-scoped facade. Membership, desired visibility and
 * constraints are all owned by the shared registry. */
internal class UiVisibilityOwner(private val id:String) {
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun owns(view:View)=ViewMutationRegistry.owns(view,id)
    fun active()=ViewMutationRegistry.active(id)
    fun snapshot():List<View> = ViewMutationRegistry.snapshot(id)
    fun hide(view:View,visibility:Int=View.GONE,desired:Int=ViewMutationRegistry.desired(view) ?: view.visibility) {
        if(!main())return
        ViewMutationRegistry.hide(view,id,visibility,desired) { view.visibility=it }
    }
    /** Before-proceed hook path: claim and calculate, never call the native
     * setter again. It is invoked exactly once by the hook chain. */
    fun claim(view:View,visibility:Int,desired:Int):Int? {
        if(!main())return null
        ViewMutationRegistry.claim(view,id,visibility,desired)
        return ViewMutationRegistry.hostVisibility(view,desired)
    }
    fun restore(view:View):Boolean {
        if(!main() || !owns(view))return false
        val before=view.visibility
        val released=ViewMutationRegistry.release(view,id) { view.visibility=it }
        ViewLayoutMutation.ensureLayout(view,before!=view.visibility)
        return released
    }
    fun hostRequested(view:View,desired:Int):Int? {
        if(!owns(view))return null
        // Preserve the original feature constraint (GONE or INVISIBLE).
        // Registry already owns the membership and desired visibility.
        return ViewMutationRegistry.hostVisibility(view,desired)
    }
    fun restoreAll():Int {
        if(!main())return 0
        val snapshot=snapshot()
        return snapshot.count { view->runCatching { restore(view) }.getOrDefault(false) }
    }
}
