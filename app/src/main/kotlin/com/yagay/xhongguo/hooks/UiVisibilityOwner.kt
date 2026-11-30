package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import java.util.WeakHashMap

/** Feature owns membership; the shared registry alone owns host visibility.
 * Restoration removes only this feature's constraint. */
internal class UiVisibilityOwner(private val id:String) {
    private val members=WeakHashMap<View,Boolean>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun owns(view:View)=main() && members.containsKey(view)
    fun active()=main() && members.isNotEmpty()
    fun snapshot():List<View> = if(main())members.keys.toList() else emptyList()
    fun hide(view:View,visibility:Int=View.GONE) {
        if(!main())return
        members[view]=true
        ViewMutationRegistry.hide(view,id,visibility,view.visibility) { view.visibility=it }
    }
    /** Before-proceed hook path: claim and calculate, never call the native
     * setter again. It is invoked exactly once by the hook chain. */
    fun claim(view:View,visibility:Int,desired:Int):Int? {
        if(!main())return null
        members[view]=true
        ViewMutationRegistry.claim(view,id,visibility,desired)
        return ViewMutationRegistry.hostVisibility(view,desired)
    }
    fun restore(view:View):Boolean {
        if(!main() || members.remove(view)==null)return false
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
        val snapshot=members.keys.toList()
        for(view in snapshot)runCatching { restore(view) }
        return snapshot.size
    }
}
