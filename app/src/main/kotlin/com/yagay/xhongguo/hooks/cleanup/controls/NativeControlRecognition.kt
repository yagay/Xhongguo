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

    private fun isFullscreenWatchControl(v:View?):Boolean =
        v!=null && isInsideCurrentActivityDecor(v) &&
            NativePresentationRoles.entryRole(v)==com.yagay.xhongguo.PlayerControlPolicy.Item.WATCH_FULLSCREEN

    fun isProgressBar(v: View?): Boolean {
        if (v == null) return false
        val activity = current() ?: return false
        if(!NativeUiContract.isVideoSeekBar(v) || !isInsideCurrentActivityDecor(v))return false
        val engine=NativePlaybackSession.currentFor(activity)
        return NativeBusinessResolver.page(activity,engine)!=NativeBusinessResolver.Page.UNKNOWN
    }
}
