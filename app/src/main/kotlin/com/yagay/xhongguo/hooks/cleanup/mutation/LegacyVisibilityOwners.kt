package com.yagay.xhongguo.hooks

import android.view.View

/** Independent legacy feature constraints. The shared registry remains the
 * only holder of host-requested visibility and weak membership. */
internal enum class LegacyVisibilityRole(val id:String) {
    CONTROLS("legacy-controls"), NAVIGATION("legacy-navigation"), TOOLBAR("legacy-toolbar"), PROGRESS("legacy-progress"),
    REFRESH("legacy-refresh"), MASK("legacy-mask")
}
internal class LegacyVisibilityOwners {
    private val owners=LegacyVisibilityRole.entries.associateWith { UiVisibilityOwner(it.id) }
    fun owns(view:View)=owners.values.any { it.owns(view) }
    fun owns(view:View,role:LegacyVisibilityRole)=owners.getValue(role).owns(view)
    fun hide(view:View,role:LegacyVisibilityRole,visibility:Int)=owners.getValue(role).hide(view,visibility)
    fun claim(view:View,role:LegacyVisibilityRole,visibility:Int,desired:Int)=owners.getValue(role).claim(view,visibility,desired)
    fun restore(view:View,role:LegacyVisibilityRole)=owners.getValue(role).restore(view)
    fun snapshot(role:LegacyVisibilityRole)=owners.getValue(role).snapshot()
    fun restore(role:LegacyVisibilityRole)=owners.getValue(role).restoreAll()
    fun restoreAll()=owners.values.sumOf { it.restoreAll() }
}
