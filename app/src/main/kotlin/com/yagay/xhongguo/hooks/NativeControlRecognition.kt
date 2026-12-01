package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import com.yagay.xhongguo.LogUtil

/** Native evidence classification only. The rule engine owns every visibility mutation.
 * Current native view recognition never inherits historical resource mappings. */
internal class NativeControlRecognition(
    private val current:()->Activity?,
    private val keepNativeNavigation:()->Boolean,
    private val bottom:LegacyBottomNavigationCleaner,
    private val isInsideCurrentActivityDecor:(View?)->Boolean
) {
    private fun viewEntryName(v:View?)=ResourceNameIndex.entry(v)
    enum class QuickKind { NATIVE_NAV, NATIVE_MASK, BACKDROP, CONTROL }
    data class QuickMatch(val kind:QuickKind,val role:LegacyVisibilityRole,val visibility:Int)
    fun quick(v:View):QuickMatch? {
        fun nav(kind:QuickKind)=QuickMatch(kind,LegacyVisibilityRole.NAVIGATION,View.GONE)
        if(bottom.isNativeMainBottomFrame(v))return nav(QuickKind.NATIVE_NAV)
        if(bottom.isNativeVideoFeedBottomMask(v))return nav(QuickKind.NATIVE_MASK)
        if(bottom.isHomeBottomBackdropMarker(v))return nav(QuickKind.BACKDROP)
        val knownBackdrop=bottom.isKnownBottomBackdrop(v)
        val knownNav=bottom.isKnownMainBottomNav(v) || bottom.isMainBottomNavContainer(v)
        if(knownBackdrop || knownNav)return nav(QuickKind.CONTROL)
        val entry=viewEntryName(v)
        if(keepNativeNavigation() && (v.javaClass.name=="com.dragon.read.widget.BottomTabFrameLayout" ||
            entry in setOf("bottom_bar_layout","bottom_tab_mask")))return null
        LogUtil.incr("matchCall")
        val fullSeries=bottom.isKnownFullSeriesEntry(v) || bottom.isHomeFullSeriesEntry(v)
        val matched=isFullscreenWatchControl(v) || fullSeries
        if(!matched)return null
        LogUtil.incr("matchHit")
        val collapse=fullSeries
        return QuickMatch(QuickKind.CONTROL,LegacyVisibilityRole.CONTROLS,if(collapse)View.GONE else View.INVISIBLE)
    }

    private fun isFullscreenWatchControl(v: View?): Boolean {
        if (v !is LinearLayout || !isInsideCurrentActivityDecor(v)) return false
        try { if (v.id > 0) return false } catch (_: Throwable) {}
        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val widthDp = width / density
        val heightDp = height / density
        val leftDp = v.paddingLeft / density
        val topDp = v.paddingTop / density
        val rightDp = v.paddingRight / density
        val bottomDp = v.paddingBottom / density
        val bgOk = try { v.background?.javaClass?.name == "android.graphics.drawable.GradientDrawable" } catch (_: Throwable) { false }
        return bgOk && widthDp in 84f..94f && heightDp in 25f..32f &&
            leftDp in 8f..12f && rightDp in 8f..12f &&
            topDp in 4f..8f && bottomDp in 4f..8f
    }

    private val progressPages=setOf("com.dragon.read.pages.main.MainFragmentActivity",
        "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
    fun isProgressBar(v: View?): Boolean {
        if (v == null) return false
        val activity = current() ?: return false
        if(activity.javaClass.name !in progressPages)return false
        // Only plausible progress candidates require a parent walk or live engine
        // check. Timeline anchoring continues to require the exact native class.
        val exact=NativeUiContract.isVideoSeekBar(v)
        if(!exact && v !is android.widget.SeekBar)return false
        if(!isInsideCurrentActivityDecor(v))return false
        if(exact)return true
        if(NativePlaybackSession.currentFor(activity)==null)return false
        val dm = activity.resources.displayMetrics
        val w = if (v.width > 0) v.width else v.measuredWidth
        val h = if (v.height > 0) v.height else v.measuredHeight
        if (w < dm.widthPixels * 0.62f || h > dm.density * 42f) return false
        val loc = IntArray(2)
        try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return false }
        return loc[1] > dm.heightPixels * 0.50f &&
            loc[1] < dm.heightPixels * 0.96f
    }
}
