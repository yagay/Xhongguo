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
    fun hide(view:View) {
        if(!main())return
        members[view]=true
        ViewMutationRegistry.hide(view,id) { view.visibility=it }
    }
    fun hostRequested(view:View,desired:Int):Int? {
        if(!owns(view))return null
        ViewMutationRegistry.claim(view,id,View.GONE,desired)
        return ViewMutationRegistry.hostVisibility(view,desired)
    }
    fun restoreAll():Int {
        if(!main())return 0
        val snapshot=members.keys.toList();members.clear()
        for(view in snapshot)runCatching {
            val old=view.visibility
            ViewMutationRegistry.release(view,id) { view.visibility=it }
            ViewLayoutMutation.ensureLayout(view,old!=view.visibility)
        }
        return snapshot.size
    }
}
