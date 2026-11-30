package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Legacy app-bottom navigation, feed backdrop and full-series entry evidence.
 * The modern native navigation adapter owns shopping clicks; this adapter only
 * owns its reversible view visibility. */
internal class LegacyBottomNavigationCleaner(private val names:()->TargetNames.Names,
    private val pkg:()->String,private val current:()->Activity?,private val keepNavigation:()->Boolean,
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners) {
    private val gKnownMainBottomNavViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownFullSeriesEntryViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownBottomBackdropViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )
    private val bottomFrameType="com.dragon.read.widget.BottomTabFrameLayout"



    fun rememberNavigation(v:View) { synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews[v]=true } }
    fun rememberBackdrop(v:View) { synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews[v]=true } }
    fun isHomeFullSeriesEntry(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) ||
            v !is ViewGroup || !inDecor(v)) return false
        synchronized(gKnownFullSeriesEntryViews) {
            if (gKnownFullSeriesEntryViews.containsKey(v)) return true
        }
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
        val matched = matchedByText || pkg() == TargetNames.OVERSEA_PACKAGE
        if (!matched) return false

        synchronized(gKnownFullSeriesEntryViews) { gKnownFullSeriesEntryViews[v] = true }
        LogUtil.info("home full-series entry recognized: root_layout, h=${"%.1f".format(hDp)}dp")
        return true
    }

    fun isKnownFullSeriesEntry(v: View?): Boolean = if (v == null) false else
        synchronized(gKnownFullSeriesEntryViews) { gKnownFullSeriesEntryViews.containsKey(v) }

    fun isHomeBottomBackdropMarker(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) ||
            v == null || !inDecor(v)) return false
        val markerName = ResourceNameIndex.entry(v)
        val markerMatched = when {
            TargetNames.isUniversal(names()) -> markerName == "bottom_tab_mask"
            pkg() == TargetNames.OVERSEA_PACKAGE -> markerName == "bottom_tab_mask"
            names().profileId == "CN-7.3.3.18" -> markerName == "ar9"
            names().profileId == "CN-7.3.2.32" || names().profileId == "CN-7.3.1.32" -> markerName == "ar8"
            else -> markerName == "ar9" || markerName == "ar8"
        }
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
        synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews.containsKey(v) }

    fun isNativeMainBottomFrame(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) || v == null) return false
        return try {
            if(NativeMetadataAccess.extendsType(v.javaClass,bottomFrameType))return true
            if(TargetNames.isUniversal(names()))return false
            val idName = ResourceNameIndex.entry(v)
            v is ViewGroup && (idName == "aot" || idName == "bottom_bar_layout")
        } catch (_: Throwable) { false }
    }

    fun isNativeVideoFeedBottomMask(v: View?): Boolean {
        if (keepNavigation()) return false
        if (pkg() !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) || v == null) return false
        return try {
            val idName = ResourceNameIndex.entry(v)
            when {
                TargetNames.isUniversal(names()) -> idName == "bottom_tab_mask" && inDecor(v)
                pkg() == TargetNames.OVERSEA_PACKAGE -> idName == "bottom_tab_mask"
                names().profileId == "CN-7.3.3.18" -> idName == "ar9"
                names().profileId == "CN-7.3.2.32" || names().profileId == "CN-7.3.1.32" -> idName == "ar8"
                pkg() == TargetNames.CN_PACKAGE -> idName == "ar9" || idName == "ar8"
                else -> false
            }
        } catch (_: Throwable) { false }
    }



    fun collapseNativeMainBottomFrame(v: View?) {
        if (keepNavigation()) return
        if (v == null || !enabled()) return
        if (!isNativeMainBottomFrame(v)) return
        try {
            synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews[v] = true }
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
        if (v == null || !enabled()) return
        if (!isNativeVideoFeedBottomMask(v)) return
        try {
            synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews[v] = true }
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
        if (act == null || pkg() !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE)) return null
        val fieldView=runCatching {
            val type=Class.forName(bottomFrameType,false,act.classLoader)
            ContractResolver.typedField(act.javaClass,type)?.get(act) as? View
        }.getOrNull()
        if(isNativeMainBottomFrame(fieldView) && fieldView?.rootView===act.window?.decorView)return fieldView
        val universal=TargetNames.isUniversal(names())
        val fieldCandidates = if(universal)emptyList() else when (pkg()) {
            TargetNames.CN_PACKAGE -> listOf("H", "G")
            TargetNames.OVERSEA_PACKAGE -> listOf("G", "H")
            else -> emptyList()
        }
        for (fieldName in fieldCandidates) {
            try {
                val byField = ContractResolver.legacyReadField(act,fieldName) as? View
                if (isNativeMainBottomFrame(byField)) return byField
            } catch (_: Throwable) {}
        }
        val idCandidates = if(universal)emptyList() else when (pkg()) {
            TargetNames.CN_PACKAGE -> listOf("aot", "bottom_bar_layout")
            TargetNames.OVERSEA_PACKAGE -> listOf("bottom_bar_layout", "aot")
            else -> emptyList()
        }
        for (entry in idCandidates) {
            try {
                val id = ResourceNameIndex.id(act.resources,pkg(),entry)
                if (id != 0) {
                    val byId = act.findViewById<View>(id)
                    if (isNativeMainBottomFrame(byId)) return byId
                }
            } catch (_: Throwable) {}
        }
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
        if (!enabled()) return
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
        synchronized(gKnownMainBottomNavViews) { if (gKnownMainBottomNavViews.containsKey(v)) return true }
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
        synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews[v] = true }
        LogUtil.info("main bottom nav recognized: ${v.javaClass.name}, h=${"%.1f".format(hDp)}dp, labels=$hitCount, slots=$structuralSlots")
        return true
    }

    fun isKnownMainBottomNav(v: View?): Boolean = if (v == null || keepNavigation()) false else
        synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews.containsKey(v) }
}
