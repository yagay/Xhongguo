package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Legacy app-bottom navigation, feed backdrop and full-series entry evidence.
 * The modern native navigation adapter owns shopping clicks; this adapter only
 * owns its reversible view visibility. */
internal class LegacyBottomNavigationCleaner(private val pkg:()->String,private val current:()->Activity?,private val keepNavigation:()->Boolean,
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners) {
    private val gKnownMainBottomNavViews = WeakIdentityStore<View, java.lang.ref.WeakReference<Activity>>()

    private val gKnownFullSeriesEntryViews = WeakIdentityStore<View, java.lang.ref.WeakReference<Activity>>()

    private val gKnownBottomBackdropViews = WeakIdentityStore<View, java.lang.ref.WeakReference<Activity>>()
    private val bottomFrameType="com.dragon.read.widget.BottomTabFrameLayout"



    private fun remember(store:WeakIdentityStore<View,java.lang.ref.WeakReference<Activity>>,v:View) {
        val owner=current() ?: return
        if(!inDecor(v))return
        synchronized(store) { store[v]=java.lang.ref.WeakReference(owner) }
    }
    private fun known(store:WeakIdentityStore<View,java.lang.ref.WeakReference<Activity>>,v:View):Boolean {
        val owner=current() ?: return false
        return inDecor(v) && synchronized(store) { store[v]?.get()===owner }
    }
    fun rememberNavigation(v:View)=remember(gKnownMainBottomNavViews,v)
    fun rememberBackdrop(v:View)=remember(gKnownBottomBackdropViews,v)
    fun hasRebindEvidence()=gKnownFullSeriesEntryViews.isNotEmpty() || gKnownMainBottomNavViews.isNotEmpty() || gKnownBottomBackdropViews.isNotEmpty()
    fun beforeBind(root:View?) {
        if(root==null)return
        fun descendant(view:View):Boolean {
            var node:View?=view
            repeat(80) {
                if(node===root)return true
                node=node?.parent as? View ?: return false
            }
            return false
        }
        fun release(store:WeakIdentityStore<View,java.lang.ref.WeakReference<Activity>>,role:LegacyVisibilityRole) {
            val matched=synchronized(store) { store.keys().filter(::descendant) }
            for(view in matched) {
                synchronized(store) { store.remove(view) }
                visibility.restore(view,role)
            }
        }
        release(gKnownFullSeriesEntryViews,LegacyVisibilityRole.CONTROLS)
        release(gKnownMainBottomNavViews,LegacyVisibilityRole.NAVIGATION)
        release(gKnownBottomBackdropViews,LegacyVisibilityRole.NAVIGATION)
    }
    fun isHomeFullSeriesEntry(v:View?):Boolean {
        if(keepNavigation() || pkg()!=TargetNames.CN_PACKAGE || v==null || !inDecor(v))return false
        if(NativePresentationRoles.entryRole(v)!=com.yagay.xhongguo.PlayerControlPolicy.Item.FULL_SERIES)return false
        remember(gKnownFullSeriesEntryViews,v)
        return true
    }
    fun isKnownFullSeriesEntry(v:View?):Boolean = v!=null && !keepNavigation() &&
        known(gKnownFullSeriesEntryViews,v) && NativePresentationRoles.entryRole(v)==com.yagay.xhongguo.PlayerControlPolicy.Item.FULL_SERIES

    fun isHomeBottomBackdropMarker(v:View?):Boolean = v!=null && !keepNavigation() &&
        pkg()==TargetNames.CN_PACKAGE && inDecor(v) && ResourceNameIndex.entry(v)=="bottom_tab_mask"

    fun isKnownBottomBackdrop(v: View?): Boolean = if (v == null || keepNavigation()) false else
        known(gKnownBottomBackdropViews,v)

    fun isNativeMainBottomFrame(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() != TargetNames.CN_PACKAGE || v == null) return false
        return try {
            NativeMetadataAccess.extendsType(v.javaClass,bottomFrameType)
        } catch (_: Throwable) { false }
    }

    fun isNativeVideoFeedBottomMask(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() != TargetNames.CN_PACKAGE || v == null) return false
        return try {
            val idName = ResourceNameIndex.entry(v)
            idName == "bottom_tab_mask" && inDecor(v)
        } catch (_: Throwable) { false }
    }



    fun collapseNativeMainBottomFrame(v: View?) {
        if (keepNavigation()) return
        if (v == null || !enabled() || !NativeWindowRoots.acceptsHotView(current(),v)) return
        if (!isNativeMainBottomFrame(v)) return
        try {
            rememberNavigation(v)
            if (v.visibility != View.GONE || ViewMutationRegistry.desired(v)==View.VISIBLE) {
                val oldHeight = if (v.height > 0) v.height else v.measuredHeight
                visibility.hide(v,LegacyVisibilityRole.NAVIGATION,View.GONE)
                LogUtil.info("底部原生栏已折叠 | pkg=${pkg()} | id=${ResourceNameIndex.entry(v)} | h=${oldHeight}px")
            }
            v.requestLayout()
            (v.parent as? View)?.requestLayout()
            // App-tab visibility must not change the OS navigation bar's insets.
            LogUtil.incr("nativeBottomFrameCollapse")
        } catch (e: Throwable) {
            LogUtil.warn("collapse native BottomTabFrameLayout failed: $e")
        }
    }

    fun collapseNativeVideoFeedBottomMask(v: View?) {
        if (v == null || !enabled() || !NativeWindowRoots.acceptsHotView(current(),v)) return
        if (!isNativeVideoFeedBottomMask(v)) return
        try {
            rememberBackdrop(v)
            if (v.visibility != View.GONE || ViewMutationRegistry.desired(v)==View.VISIBLE) {
                val oldHeight = if (v.height > 0) v.height else v.measuredHeight
                visibility.hide(v,LegacyVisibilityRole.NAVIGATION,View.GONE)
                LogUtil.info("短视频底部 mask 已折叠 | pkg=${pkg()} | id=${ResourceNameIndex.entry(v)} | h=${oldHeight}px")
            }
            v.requestLayout()
            (v.parent as? View)?.requestLayout()
            LogUtil.incr("nativeVideoFeedBottomMaskCollapse")
        } catch (e: Throwable) {
            LogUtil.warn("collapse VideoFeedTabBottomMask failed: $e")
        }
    }

    private fun findNativeMainBottomFrame(act: Activity?): View? {
        if (act == null || pkg() != TargetNames.CN_PACKAGE) return null
        val fieldView=runCatching {
            val type=Class.forName(bottomFrameType,false,act.classLoader)
            ContractResolver.typedField(act.javaClass,type)?.get(act) as? View
        }.getOrNull()
        if(isNativeMainBottomFrame(fieldView) && fieldView?.rootView===act.window?.decorView)return fieldView
        fun walk(v: View?): View? {
            if (v == null) return null
            if (isNativeMainBottomFrame(v)) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) {
                val hit = walk(v.getChildAt(i))
                if (hit != null) return hit
            }
            return null
        }
        return try { walk(act.window?.decorView) } catch (_: Throwable) { null }
    }

    fun enforceNativeMainBottomHidden(act: Activity?) {
        if (!enabled() || act==null || current()!==act) return
        collapseNativeMainBottomFrame(findNativeMainBottomFrame(act))
    }

    fun collapseHomeBottomBackdrop(marker: View?) {
        if (marker == null || !enabled()) return

        if (isNativeVideoFeedBottomMask(marker) || isHomeBottomBackdropMarker(marker) || isKnownBottomBackdrop(marker)) {
            collapseNativeVideoFeedBottomMask(marker)
            enforceNativeMainBottomHidden(current())
        }
    }

    fun isMainBottomNavContainer(v:View?):Boolean {
        if(keepNavigation() || pkg()!=TargetNames.CN_PACKAGE || v !is ViewGroup || !inDecor(v))return false
        if(!NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.widget.BottomTabBarLayout"))return false
        rememberNavigation(v)
        return true
    }

    fun isKnownMainBottomNav(v: View?): Boolean = if (v == null || keepNavigation()) false else
        known(gKnownMainBottomNavViews,v)
}
