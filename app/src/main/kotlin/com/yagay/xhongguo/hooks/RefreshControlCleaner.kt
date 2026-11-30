package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Shared classification and reversible claim for refresh accessory routes. */
internal class RefreshControlCleaner(
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners
) {
    private val known=java.util.Collections.synchronizedMap(java.util.WeakHashMap<View,Boolean>())
    fun matches(v:View)=synchronized(known) { known.containsKey(v) } || isRefreshAccessoryContainer(v)
    fun remember(v:View) { synchronized(known) { known[v]=true } }
    private fun isRefreshText(text: String): Boolean {
        val t = text.lowercase()
        return text.contains("下拉刷新") || text.contains("刷新内容") || text.contains("松开刷新") ||
            text.contains("正在刷新") || t.contains("pull to refresh") || t.contains("release to refresh") ||
            t.contains("refreshing")
    }

    private fun isRefreshAccessoryContainer(v: View?): Boolean {
        if (v !is ViewGroup || !inDecor(v)) return false
        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val hDp = height / density
        if (hDp !in 39f..56f) return false
        val screenW = try { v.resources.displayMetrics.widthPixels } catch (_: Throwable) { width }
        if (screenW > 0 && width.toFloat() / screenW.toFloat() < 0.93f) return false

        if (texts(v, 4).any(::isRefreshText)) return true
        val idName = ResourceNameIndex.entry(v)
        if (idName == "root_layout") {
            val parent = v.parent as? View
            if (texts(parent, 3).any(::isRefreshText)) return true
        }
        return false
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
