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
    fun isHomeFullSeriesEntry(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() != TargetNames.CN_PACKAGE ||
            v !is ViewGroup || !inDecor(v)) return false
        if(isKnownFullSeriesEntry(v))return true
        if (v.javaClass.name != "android.widget.FrameLayout") return false
        if (ResourceNameIndex.entry(v) != "root_layout") return false

        val dm = try { v.resources.displayMetrics } catch (_: Throwable) { return false }
        val density = dm.density.coerceAtLeast(0.1f)
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val hDp = height / density
        if (hDp !in 41f..47.5f) return false
        if (width.toFloat() / dm.widthPixels.coerceAtLeast(1).toFloat() < 0.94f) return false

        val loc = IntArray(2)
        try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return false }

        if (loc[1] < dm.heightPixels * 0.68f) return false

        val texts = texts(v, 5)
        val matchedByText = texts.any { raw ->
            val text = raw.replace(" ", "")
            val lower = text.lowercase()
            text.contains("观看完整漫剧") || text.contains("观看完整短剧") ||
                text.contains("观看全集") || text.contains("完整剧集") ||
                lower.contains("watchall") || lower.contains("allepisodes") || lower.contains("fullseries") ||
                (text.contains("观看") && Regex("全\\d+集").containsMatchIn(text))
        }
        val matched = matchedByText
        if (!matched) return false

        remember(gKnownFullSeriesEntryViews,v)
        LogUtil.info("home full-series entry recognized: root_layout, h=${"%.1f".format(hDp)}dp")
        return true
    }

    fun isKnownFullSeriesEntry(v: View?): Boolean = v!=null && !keepNavigation() &&
        ResourceNameIndex.entry(v)=="root_layout" && known(gKnownFullSeriesEntryViews,v)

    fun isHomeBottomBackdropMarker(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() != TargetNames.CN_PACKAGE ||
            v == null || !inDecor(v)) return false
        val markerName = ResourceNameIndex.entry(v)
        val markerMatched = markerName == "bottom_tab_mask"
        if (!markerMatched) return false
        val dm = try { v.resources.displayMetrics } catch (_: Throwable) { return false }
        val density = dm.density.coerceAtLeast(0.1f)
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val hDp = height / density
        if (hDp !in 50f..61f) return false
        if (width.toFloat() / dm.widthPixels.coerceAtLeast(1).toFloat() < 0.94f) return false
        val loc = IntArray(2)
        try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return false }
        return loc[1] + height >= dm.heightPixels * 0.94f
    }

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

    private val mainBottomNavLabels=NativeNavigationIndex.labels

    fun isMainBottomNavContainer(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() != TargetNames.CN_PACKAGE || v !is ViewGroup || !inDecor(v)) return false
        if(isKnownMainBottomNav(v))return true
        if(NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.widget.BottomTabBarLayout")) {
            rememberNavigation(v)
            return true
        }
        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val hDp = height / density
        if (hDp !in 38f..105f) return false
        val dm = try { v.resources.displayMetrics } catch (_: Throwable) { null } ?: return false
        if (width.toFloat() / dm.widthPixels.coerceAtLeast(1).toFloat() < 0.90f) return false
        val loc = IntArray(2)
        try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return false }
        if (loc[1] < dm.heightPixels * 0.55f) return false
        val labels = texts(v, 5).map { it.trim() }.toSet()
        val hitCount = mainBottomNavLabels.count { target -> labels.any { it == target } }

        var structuralSlots = 0
        if (v.childCount in 4..7) {
            for (i in 0 until v.childCount) {
                val child = v.getChildAt(i) ?: continue
                val cw = if (child.width > 0) child.width else child.measuredWidth
                val ch = if (child.height > 0) child.height else child.measuredHeight
                val cwRatio = cw.toFloat() / dm.widthPixels.coerceAtLeast(1).toFloat()
                val chDp = ch / density
                if (cwRatio in 0.12f..0.30f && chDp >= 24f) structuralSlots++
            }
        }
        val nearBottom = loc[1] + height >= dm.heightPixels * 0.90f
        val structuralMatch = nearBottom && (
            structuralSlots >= 4 ||

                (v.childCount == 5 && hDp in 48f..88f)
            )
        if (hitCount < 4 && !structuralMatch) return false
        rememberNavigation(v)
        LogUtil.info("main bottom nav recognized: ${v.javaClass.name}, h=${"%.1f".format(hDp)}dp, labels=$hitCount, slots=$structuralSlots")
        return true
    }

    fun isKnownMainBottomNav(v: View?): Boolean = if (v == null || keepNavigation()) false else
        known(gKnownMainBottomNavViews,v)
}
