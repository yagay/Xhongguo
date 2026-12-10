package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Shared classification and reversible claim for refresh accessory routes. */
internal class RefreshControlCleaner(
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners
) {
    private val known=WeakIdentityStore<View,Boolean>()
    fun matches(v:View)=synchronized(known) { known.containsKey(v) } || isRefreshAccessoryContainer(v)
    fun remember(v:View) { synchronized(known) { known[v]=true } }
    // Only a dedicated accessory resource within the native manual-refresh layout.
    // The native admission gate prevents the gesture; never hide a feed container.
    private fun isRefreshAccessoryContainer(v:View?):Boolean {
        if(v !is ViewGroup || !inDecor(v))return false
        if(ResourceNameIndex.entry(v) !in setOf("pull_refresh_header","refresh_header","refresh_hint"))return false
        return UiTraversalEngine.ancestor(v,8) { node ->
            node!==v && NativeMetadataAccess.extendsType(node.javaClass,NativeFeedRefresh.LAYOUT)
        }!=null
    }

    fun hide(v: View?) {
        if(v==null || !enabled())return
        try {
            synchronized(known) { known[v] = true }
            if(v.visibility!=View.GONE || ViewMutationRegistry.desired(v)==View.VISIBLE) {

                visibility.hide(v,LegacyVisibilityRole.REFRESH,View.GONE)
                v.requestLayout()
                (v.parent as? View)?.requestLayout()
                LogUtil.incr("refreshAccessoryHide")
            }
        } catch (_: Throwable) {}
    }


    fun restore() {
        synchronized(known) { known.clear() }
        val count=visibility.restore(LegacyVisibilityRole.REFRESH)
        if(count>0)LogUtil.info("restore refresh accessories: $count")
    }
}
