package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Legacy toolbar recognition and visibility are co-located; layout listeners
 * always revalidate the current page and settings. */
internal class SeriesToolbarController(private val names:()->TargetNames.Names,
    private val current:()->Activity?,private val configured:()->Boolean,
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners) {
    private val gSeriesGuardedViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownSeriesToolbars = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Int>()
    )

    fun installGuard(v: View?) {
        if (names().seriesToolbarProfile == "none" || v !is ViewGroup) return
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return
        try { if (v.id > 0) return } catch (_: Throwable) {}
        synchronized(gSeriesGuardedViews) {
            if (gSeriesGuardedViews.containsKey(v)) return
            gSeriesGuardedViews[v] = true
        }
        try {
            v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                if (!enabled()) return@addOnLayoutChangeListener
                val kind = kind(view)
                if (kind != 0) remember(view, kind)
                if (kind != 0 && view.visibility == View.VISIBLE) {

                    visibility.hide(view,LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
                    LogUtil.incr("seriesLayoutGuardHide")
                }
            }
        } catch (_: Throwable) {}
    }

    fun guardMask():Int =
        if(configured() && names().seriesToolbarProfile!="none")LegacyUiRules.TOOLBAR_GUARD else 0

    fun kind(v: View?): Int {
        if (names().seriesToolbarProfile == "none" || v !is ViewGroup) return 0
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return 0

        if (!inDecor(v)) return 0
        try { if (v.id > 0) return 0 } catch (_: Throwable) {}
        if (v.paddingLeft != 0 || v.paddingTop != 0 || v.paddingRight != 0 || v.paddingBottom != 0) return 0
        try {
            val lp = v.layoutParams
            if (lp is ViewGroup.MarginLayoutParams &&
                (lp.leftMargin != 0 || lp.topMargin != 0 || lp.rightMargin != 0 || lp.bottomMargin != 0)) return 0
        } catch (_: Throwable) {}

        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return 0
        val widthDp = width / density
        val heightDp = height / density
        val parentWidth = ((v.parent as? View)?.width ?: 0).takeIf { it > 0 }
            ?: try { v.resources.displayMetrics.widthPixels } catch (_: Throwable) { width }
        val widthRatio = if (parentWidth > 0) width.toFloat() / parentWidth.toFloat() else 1f
        val totalInsetDp = if (parentWidth >= width) (parentWidth - width) / density else 0f

        when (names().seriesToolbarProfile) {
            "auto" -> {
                val act = current()
                if (act?.javaClass?.name !=
                    "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
                    return 0
                val loc = IntArray(2)
                try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return 0 }
                val screenHeight = act.resources.displayMetrics.heightPixels
                val validShape = heightDp in 33f..58f &&
                    widthRatio >= 0.82f && v.childCount in 2..16
                if (!validShape) return 0
                val labels = texts(v, 4).map { it.replace(" ", "") }
                val contentEvidence = labels.any { t ->
                    t.contains("全集") || t.contains("选集") ||
                        t.contains("第") && t.contains("集") ||
                        t.contains("播放") || t.contains("返回")
                } || (0 until v.childCount).any { idx ->
                    v.getChildAt(idx) is android.widget.SeekBar
                }
                // Do not hide a fullscreen dialog or a random panel just
                // because it happens to have the same size as a toolbar.
                if (!contentEvidence) return 0
                if (loc[1] >= 0 && loc[1] < screenHeight * 0.17f) return 1
                if (loc[1] > screenHeight * 0.62f &&
                    loc[1] < screenHeight * 0.97f) return 2
            }
            "oversea73132" -> {
                val isTop = v.childCount == 9 && heightDp in 40f..48f &&
                    (widthDp >= 400f || widthRatio >= 0.97f)
                if (isTop) return 1
                val isBottom = v.childCount == 3 && heightDp in 36f..44f &&
                    (widthDp in 378f..408f || totalInsetDp in 24f..42f)
                if (isBottom) return 2
            }
            "cn73318" -> {

                val isTop = heightDp in 41f..47f && (widthDp >= 410f || widthRatio >= 0.97f)
                if (isTop) return 1

                val isBottom = heightDp in 36f..44f &&
                    (widthDp in 378f..408f || totalInsetDp in 24f..42f)
                if (isBottom) return 2
            }
        }
        return 0
    }

    fun remember(v: View?, kind: Int) {
        if (v == null || kind == 0) return
        synchronized(gKnownSeriesToolbars) { gKnownSeriesToolbars[v] = kind }
    }

    fun snapshot(): List<Pair<View, Int>> = synchronized(gKnownSeriesToolbars) {
        gKnownSeriesToolbars.entries.mapNotNull { (view, kind) ->
            if (view.windowToken != null || view.isAttachedToWindow) Pair(view, kind) else null
        }
    }

    fun hide(v: View?):Boolean {
        if (v == null || !enabled()) return false
        val kind = kind(v)
        if (kind == 0) return false
        remember(v, kind)
        try {
            if(v.visibility==View.VISIBLE || ViewMutationRegistry.desired(v)==View.VISIBLE) {

                visibility.hide(v,LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
                LogUtil.incr(if (kind == 1) "seriesTopHide" else "seriesBottomHide")
            }
        } catch (_: Throwable) {}
        return true
    }
}
