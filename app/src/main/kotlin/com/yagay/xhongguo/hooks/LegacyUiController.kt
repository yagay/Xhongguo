package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.graphics.Color
import android.view.WindowManager
import android.view.WindowInsetsController
import android.widget.*
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.hooks.OfficialPlaybackProbe
import com.yagay.xhongguo.BuildConfig
import com.yagay.xhongguo.UpdateChecker
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Compatibility UI backend. The existing verified native signatures stay
 * isolated here; shared UI scan, visibility ownership and playback events
 * coordinate this backend with modern player control cleanup. */
internal class LegacyUiController(
    private val mainHandler:Handler,
    private val settings:()->RuntimeFeatureSettings,
    private val names:()->TargetNames.Names,
    private val pkg:()->String,
    private val current:()->Activity?,
    private val nativeNavigation:()->Boolean,
    private val windowReapply:(Activity?,String,Boolean)->Unit
) {
    private val gNames get()=names()
    private val gPkg get()=pkg()
    private val gCurrentActivity get()=current()
    private val gMasterOn get()=settings().master
    private val gControlOn get()=settings().controls
    private val gDisableShoppingMall get()=settings().shoppingMall
    private val gMiniPlayerOn get()=PlaybackRuntimeConfig.current().videoMini
    private val gPlayerOn get()=settings().player
    private val gAdOn get()=settings().ads
    private val gRefreshOff get()=settings().refresh
    private val gNavBarOff get()=settings().navBar
    private val gProgressOff get()=settings().progress
    private val gRestoreControlsOnPause get()=settings().restorePause
    private var gNextMineUiScanAt=0L
    private fun dp(ctx:Context,value:Float)=(value*ctx.resources.displayMetrics.density+0.5f).toInt()
    private fun keepNativeNavigation()=nativeNavigation()
    private fun reapplyAfterWindowModeChange(a:Activity?,reason:String,refresh:Boolean)=windowReapply(a,reason,refresh)
    fun invalidateMineScan() { gNextMineUiScanAt=0L }
    fun invalidateShoppingScan() { gNextShoppingTabScanAt=0L }
    fun resetResourceIds() {
        gTargetIdSet.clear()
        gProgressIdSet.clear()
        gPauseRestoreIdSet.clear()
    }
    fun seedResourceIds() {
        if (gNames.useLegacySeedIds) seedIds.forEach { gTargetIdSet.add(it) }
        gNames.staticHideIds.forEach { gTargetIdSet.add(it) }
        gNames.staticProgressIds.forEach { gProgressIdSet.add(it) }
        gNames.pauseRestoreIds.forEach { gPauseRestoreIdSet.add(it) }
        LogUtil.info("资源兼容：hideIds=${gTargetIdSet.joinToString { "0x%08X".format(it) }} | progressIds=${gProgressIdSet.joinToString { "0x%08X".format(it) }} | pauseIds=${gPauseRestoreIdSet.joinToString { "0x%08X".format(it) }}")

    }

    @Volatile private var lastAppliedPause=false
    val gVideoPaused:Boolean get()=if(TargetNames.isUniversal(gNames))
        NativePlaybackSession.pausedFor(gCurrentActivity) ?: false else lastAppliedPause

    private val gRightViewAgencies=WeakNativeRegistry<Unit>()
    private val gForcedShortMaskVisibility = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val legacyViews=UiVisibilityOwner("legacy-ui")

    private data class PauseForcedState(
        val visibility: Int,
        val alpha: Float,
        val translationX: Float,
        val translationY: Float,
    )
    private val gPauseForcedStates = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, PauseForcedState>()
    )

    private val gCleanMaskViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )
    private val gInternalViewMutation = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val gInsideFeedBottomMarginWrite = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val gSeriesGuardedViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownSeriesToolbars = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Int>()
    )

    private val gKnownRefreshAccessoryViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownMainBottomNavViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownFullSeriesEntryViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gKnownBottomBackdropViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gSavedNativeNavBarColors = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<Activity, Int>()
    )

    private val gFeedViewportNativeBottomMargins = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Int>()
    )
    private val gKnownFeedViewportViews = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, Boolean>()
    )

    private val gVideoToolbarLayers=WeakNativeRegistry<Unit>()
    private val gToolbarBaseLayers=WeakNativeRegistry<Unit>()
    private val gShortVideoHolders=WeakNativeRegistry<Int>()
    private val gShortSeriesFragments=WeakNativeRegistry<Unit>()
    private val gCnHomeFragments=WeakNativeRegistry<Unit>()


    private val gTargetIdSet = mutableSetOf<Int>()
    private val gProgressIdSet = mutableSetOf<Int>()
    private val gPauseRestoreIdSet = mutableSetOf<Int>()
    private val hideClasses: List<String> get() = listOf(gNames.hideView1, gNames.hideView2).filter { it.isNotBlank() }

    private val seedIds = intArrayOf(
        0x7F0B03E3, 0x7F0B071E, 0x7F0B0412,
        0x7F0B0BCB, 0x7F0A00D2, 0x7F0B0C6A,
    )


    private val resolvedIdCache=java.util.WeakHashMap<android.content.res.Resources,MutableMap<String,Int>>()
    private fun resolveEntryId(
        entry: String,
        root: View?,
        targetSet: MutableSet<Int> = gTargetIdSet,
        logPrefix: String = "资源",
    ) {
        if (root == null) return
        try {
            val resources=root.resources
            val key=gPkg+":"+entry
            val ids=synchronized(resolvedIdCache) { resolvedIdCache.getOrPut(resources) { HashMap() } }
            val id=synchronized(ids) {
                ids[key] ?: resources.getIdentifier(entry,"id",gPkg).also { if(it>0)ids[key]=it }
            }
            if (id > 0 && targetSet.add(id)) LogUtil.info("$logPrefix $entry ID: $id")
        } catch (_: Exception) {}
    }
    private fun resolvePauseRestoreIds(root: View?) {
        if (root == null) return
        when (gNames.profileId) {
            "OVERSEA-7.3.1.32" -> {
                resolveEntryId("right_interact_container", root, gPauseRestoreIdSet, "暂停恢复资源")
                resolveEntryId("ly_tools_bar_icon", root, gPauseRestoreIdSet, "暂停恢复资源")
            }
            "CN-7.3.3.18" -> resolveEntryId("fxu", root, gPauseRestoreIdSet, "暂停恢复资源")
        }
    }
    private fun quickMatch(v: View?): Boolean {
        if (v == null) return false
        if (keepNativeNavigation()) {
            val entry = viewEntryName(v)
            if (v.javaClass.name == "com.dragon.read.widget.BottomTabFrameLayout" ||
                entry == "bottom_bar_layout" || entry == "aot" ||
                entry == "bottom_tab_mask" || entry == "ar8" || entry == "ar9") return false
        }
        LogUtil.incr("matchCall")
        try { val id = v.id; if (id > 0 && gTargetIdSet.contains(id)) { LogUtil.incr("matchHit"); return true } } catch (_: Exception) {}
        try { if (v.javaClass.name in hideClasses) { LogUtil.incr("matchHit"); return true } } catch (_: Exception) {}
        if (isFullscreenWatchControl(v)) { LogUtil.incr("matchHit"); return true }
        if (isKnownFullSeriesEntry(v) || isHomeFullSeriesEntry(v)) { LogUtil.incr("matchHit"); return true }
        if (isKnownBottomBackdrop(v) || isHomeBottomBackdropMarker(v)) { LogUtil.incr("matchHit"); return true }
        return false
    }

    private fun isFullscreenWatchControl(v: View?): Boolean {
        if (!gNames.structuralFullscreenWatch || v !is LinearLayout) return false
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

    private fun isInsideCurrentActivityDecor(v: View?): Boolean {
        if (v == null) return false
        val decor = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null } ?: return false
        var node: View? = v
        var guard = 0
        while (node != null && guard++ < 80) {
            if (node === decor) return true
            node = node.parent as? View
        }
        return false
    }

    private fun viewEntryName(v:View?):String=ResourceNameIndex.entry(v)

    fun collectUiTexts(root: View?, maxDepth: Int = 4): List<String> {
        if (root == null) return emptyList()
        val out = ArrayList<String>(8)
        fun walk(v: View, depth: Int) {
            if (depth > maxDepth || out.size >= 24) return
            if (v is TextView) {
                val text = try { v.text?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
                if (text.isNotEmpty()) out.add(text)
            }
            val desc = try { v.contentDescription?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            if (desc.isNotEmpty()) out.add(desc)
            if (v is ViewGroup) {
                val index=UiTraversalEngine.current()
                if(index!=null)for(child in index.direct(v)) {
                    if(out.size>=24)break
                    walk(child,depth+1)
                } else for(i in 0 until v.childCount) {
                    if(out.size>=24)break
                    walk(v.getChildAt(i),depth+1)
                }
            }
        }
        walk(root, 0)
        return out
    }

    private fun isRefreshText(text: String): Boolean {
        val t = text.lowercase()
        return text.contains("下拉刷新") || text.contains("刷新内容") || text.contains("松开刷新") ||
            text.contains("正在刷新") || t.contains("pull to refresh") || t.contains("release to refresh") ||
            t.contains("refreshing")
    }

    private fun isRefreshAccessoryContainer(v: View?): Boolean {
        if (v !is ViewGroup || !isInsideCurrentActivityDecor(v)) return false
        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return false
        val hDp = height / density
        if (hDp !in 39f..56f) return false
        val screenW = try { v.resources.displayMetrics.widthPixels } catch (_: Throwable) { width }
        if (screenW > 0 && width.toFloat() / screenW.toFloat() < 0.93f) return false

        if (collectUiTexts(v, 4).any(::isRefreshText)) return true
        val idName = viewEntryName(v)
        if (idName == "root_layout") {
            val parent = v.parent as? View
            if (collectUiTexts(parent, 3).any(::isRefreshText)) return true
        }
        return false
    }

    private fun hideRefreshAccessory(v: View?) {
        if (v == null || !gMasterOn || !gRefreshOff) return
        try {
            synchronized(gKnownRefreshAccessoryViews) { gKnownRefreshAccessoryViews[v] = true }
            if(v.visibility!=View.GONE || ViewMutationRegistry.desired(v)==View.VISIBLE) {

                setModuleVisibility(v,View.GONE)
                v.requestLayout()
                (v.parent as? View)?.requestLayout()
                LogUtil.incr("refreshAccessoryHide")
            }
        } catch (_: Throwable) {}
    }


    private fun restoreRefreshAccessories() {
        val views = synchronized(gKnownRefreshAccessoryViews) {
            gKnownRefreshAccessoryViews.keys.toList().also { gKnownRefreshAccessoryViews.clear() }
        }
        val clean=gMasterOn && !(gRestoreControlsOnPause && gVideoPaused)
        for(v in views) {
            if(clean && ((gControlOn && (quickMatch(v)||isKnownMainBottomNav(v)||isKnownFullSeriesEntry(v)||isKnownBottomBackdrop(v))) ||
                (gPlayerOn && seriesToolbarKind(v)!=0) || (gProgressOff && isProgressBar(v))))continue
            restoreView(v)
        }
        if (views.isNotEmpty()) LogUtil.info("restore refresh accessories: ${views.size}")
    }

    private fun isHomeFullSeriesEntry(v: View?): Boolean {
        if (keepNativeNavigation()) return false
        if (gPkg !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) ||
            v !is ViewGroup || !isInsideCurrentActivityDecor(v)) return false
        synchronized(gKnownFullSeriesEntryViews) {
            if (gKnownFullSeriesEntryViews.containsKey(v)) return true
        }
        if (v.javaClass.name != "android.widget.FrameLayout") return false
        if (viewEntryName(v) != "root_layout") return false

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

        val texts = collectUiTexts(v, 5)
        val matchedByText = texts.any { raw ->
            val text = raw.replace(" ", "")
            val lower = text.lowercase()
            text.contains("观看完整漫剧") || text.contains("观看完整短剧") ||
                text.contains("观看全集") || text.contains("完整剧集") ||
                lower.contains("watchall") || lower.contains("allepisodes") || lower.contains("fullseries") ||
                (text.contains("观看") && Regex("全\\d+集").containsMatchIn(text))
        }
        val matched = matchedByText || gPkg == TargetNames.OVERSEA_PACKAGE
        if (!matched) return false

        synchronized(gKnownFullSeriesEntryViews) { gKnownFullSeriesEntryViews[v] = true }
        LogUtil.info("home full-series entry recognized: root_layout, h=${"%.1f".format(hDp)}dp")
        return true
    }

    private fun isKnownFullSeriesEntry(v: View?): Boolean = if (v == null) false else
        synchronized(gKnownFullSeriesEntryViews) { gKnownFullSeriesEntryViews.containsKey(v) }

    private fun isHomeBottomBackdropMarker(v: View?): Boolean {
        if (keepNativeNavigation()) return false
        if (gPkg !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) ||
            v == null || !isInsideCurrentActivityDecor(v)) return false
        val markerName = viewEntryName(v)
        val markerMatched = when {
            gPkg == TargetNames.OVERSEA_PACKAGE -> markerName == "bottom_tab_mask"
            gNames.profileId == "CN-7.3.3.18" -> markerName == "ar9"
            gNames.profileId == "CN-7.3.2.32" || gNames.profileId == "CN-7.3.1.32" -> markerName == "ar8"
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

    private fun isKnownBottomBackdrop(v: View?): Boolean = if (v == null) false else
        synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews.containsKey(v) }

    private fun isNativeMainBottomFrame(v: View?): Boolean {
        if (keepNativeNavigation()) return false
        if (gPkg !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) || v == null) return false
        return try {
            val idName = viewEntryName(v)
            v.javaClass.name == "com.dragon.read.widget.BottomTabFrameLayout" ||
                (v is ViewGroup && (idName == "aot" || idName == "bottom_bar_layout"))
        } catch (_: Throwable) { false }
    }

    private fun isNativeVideoFeedBottomMask(v: View?): Boolean {
        if (keepNativeNavigation()) return false
        if (gPkg !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE) || v == null) return false
        return try {
            val idName = viewEntryName(v)
            when {
                gPkg == TargetNames.OVERSEA_PACKAGE -> idName == "bottom_tab_mask"
                gNames.profileId == "CN-7.3.3.18" -> idName == "ar9"
                gNames.profileId == "CN-7.3.2.32" || gNames.profileId == "CN-7.3.1.32" -> idName == "ar8"
                gPkg == TargetNames.CN_PACKAGE -> idName == "ar9" || idName == "ar8"
                else -> false
            }
        } catch (_: Throwable) { false }
    }



    fun restoreNativeBottomWindowColor(act: Activity?) {
        if (act == null || gNavBarOff) return
        val color = synchronized(gSavedNativeNavBarColors) { gSavedNativeNavBarColors.remove(act) } ?: return
        try {
            act.window.navigationBarColor = color
            act.window.decorView.requestApplyInsets()
        } catch (_: Throwable) {}
    }

    private fun collapseNativeMainBottomFrame(v: View?) {
        if (keepNativeNavigation()) return
        if (v == null || !gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        if (!isNativeMainBottomFrame(v)) return
        try {
            synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews[v] = true }
            if (v.visibility != View.GONE) {

                val oldHeight = if (v.height > 0) v.height else v.measuredHeight
                setModuleVisibility(v, View.GONE)
                LogUtil.info("底部原生栏已折叠 | pkg=$gPkg | id=${viewEntryName(v)} | h=${oldHeight}px")
            }
            v.requestLayout()
            (v.parent as? View)?.requestLayout()
            // App-tab visibility must not change the OS navigation bar's insets.
            LogUtil.incr("nativeBottomFrameCollapse")
        } catch (e: Throwable) {
            LogUtil.warn("collapse native BottomTabFrameLayout failed: $e")
        }
    }

    private fun collapseNativeVideoFeedBottomMask(v: View?) {
        if (v == null || !gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        if (!isNativeVideoFeedBottomMask(v)) return
        try {
            synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews[v] = true }
            if (v.visibility != View.GONE) {

                val oldHeight = if (v.height > 0) v.height else v.measuredHeight
                setModuleVisibility(v, View.GONE)
                LogUtil.info("短视频底部 mask 已折叠 | pkg=$gPkg | id=${viewEntryName(v)} | h=${oldHeight}px")
            }
            v.requestLayout()
            (v.parent as? View)?.requestLayout()
            LogUtil.incr("nativeVideoFeedBottomMaskCollapse")
        } catch (e: Throwable) {
            LogUtil.warn("collapse VideoFeedTabBottomMask failed: $e")
        }
    }

    private fun findNativeMainBottomFrame(act: Activity?): View? {
        if (act == null || gPkg !in setOf(TargetNames.CN_PACKAGE, TargetNames.OVERSEA_PACKAGE)) return null
        val fieldCandidates = when (gPkg) {
            TargetNames.CN_PACKAGE -> listOf("H", "G")
            TargetNames.OVERSEA_PACKAGE -> listOf("G", "H")
            else -> emptyList()
        }
        for (fieldName in fieldCandidates) {
            try {
                val byField = findFieldValue(act, fieldName) as? View
                if (isNativeMainBottomFrame(byField)) return byField
            } catch (_: Throwable) {}
        }
        val idCandidates = when (gPkg) {
            TargetNames.CN_PACKAGE -> listOf("aot", "bottom_bar_layout")
            TargetNames.OVERSEA_PACKAGE -> listOf("bottom_bar_layout", "aot")
            else -> emptyList()
        }
        for (entry in idCandidates) {
            try {
                val id = act.resources.getIdentifier(entry, "id", gPkg)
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

    private fun enforceNativeMainBottomHidden(act: Activity?) {
        if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        collapseNativeMainBottomFrame(findNativeMainBottomFrame(act))
    }

    private fun findFeedViewport(root: View?): View? {
        if (root == null) return null
        try {
            if (root.javaClass.name == "androidx.viewpager2.widget.ViewPager2") return root
            val idName = viewEntryName(root)

            if (idName == "kkk" || idName == "kij" || idName == "view_pager_container") return root
        } catch (_: Throwable) {}
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val hit = findFeedViewport(root.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun reclaimFeedViewportBottomMargin(root: View?) {
        if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        val pager = findFeedViewport(root) ?: return
        try {
            synchronized(gKnownFeedViewportViews) { gKnownFeedViewportViews[pager] = true }
            val lp = pager.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val nativeBottom = lp.bottomMargin
            if (nativeBottom > 0) {

                synchronized(gFeedViewportNativeBottomMargins) {
                    gFeedViewportNativeBottomMargins[pager] = nativeBottom
                }
                lp.bottomMargin = 0
                pager.layoutParams = lp
                pager.requestLayout()
                (pager.parent as? View)?.requestLayout()
                LogUtil.info("首页视频底部占位已回收 | pkg=$gPkg | id=${viewEntryName(pager)} | ${nativeBottom}px -> 0")
                LogUtil.incr("feedViewportBottomMarginReclaim")
            }
        } catch (e: Throwable) {
            LogUtil.warn("reclaim feed viewport bottom margin failed: $e")
        }
    }

    private fun enforceKnownFeedViewportBottomMargin() {
        if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        val views = synchronized(gKnownFeedViewportViews) { gKnownFeedViewportViews.keys.toList() }
        for (pager in views) reclaimFeedViewportBottomMargin(pager)
    }

    private fun restoreFeedViewportBottomMargins(clear: Boolean = true) {
        val entries = synchronized(gFeedViewportNativeBottomMargins) {
            gFeedViewportNativeBottomMargins.entries.map { it.key to it.value }.also {
                if (clear) gFeedViewportNativeBottomMargins.clear()
            }
        }
        for ((pager, bottom) in entries) {
            try {
                val lp = pager.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                if (lp.bottomMargin != bottom) {
                    lp.bottomMargin = bottom
                    pager.layoutParams = lp
                    pager.requestLayout()
                    (pager.parent as? View)?.requestLayout()
                }
            } catch (_: Throwable) {}
        }
        if (clear) synchronized(gKnownFeedViewportViews) { gKnownFeedViewportViews.clear() }
        if (entries.isNotEmpty()) LogUtil.info("首页视频底部占位已恢复 | count=${entries.size}")
    }

    private fun collapseHomeBottomBackdrop(marker: View?) {
        if (marker == null || !gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return

        if (isNativeVideoFeedBottomMask(marker) || isHomeBottomBackdropMarker(marker) || isKnownBottomBackdrop(marker)) {
            collapseNativeVideoFeedBottomMask(marker)
            enforceNativeMainBottomHidden(gCurrentActivity)
        }
    }

    // Only the shopping tab and its dedicated activity are blocked. In particular
    // SeriesBookMallTabFragment and SeriesMallFragment are SHORT-DRAMA screens,
    // not the e-commerce shopping mall, and must remain functional.
    val SHOP_ACTIVITY =
        "com.dragon.read.component.biz.impl.mall.activity.MallPageActivity"
    val MAIN_TAB_ACTIVITY =
        "com.dragon.read.pages.main.MainFragmentActivity"
    private val shoppingTabClaims=UiVisibilityOwner("shopping-tab")
    private var gNextShoppingTabScanAt = 0L

    fun isShoppingMallDisabled(): Boolean =
        gMasterOn && gDisableShoppingMall && gPkg == TargetNames.CN_PACKAGE

    private fun hasExactText(view: View?, value: String, depth: Int = 0): Boolean {
        if (view == null || depth > 5) return false
        if (view is TextView &&
            view.text?.toString()?.trim()?.replace(" ", "") == value) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasExactText(view.getChildAt(i), value, depth + 1)) return true
            }
        }
        return false
    }

    fun findMallBottomBarRoot(act:Activity):ViewGroup? {
        if(act.javaClass.name!=MAIN_TAB_ACTIVITY)return null
        return NativeNavigationIndex.resolve(act) { discoverMallBottomBarRoot(act) }
    }
    private fun discoverMallBottomBarRoot(act:Activity):ViewGroup? {
        for (entry in listOf("bottom_bar_layout", "aot")) {
            try {
                val id = act.resources.getIdentifier(entry, "id", gPkg)
                if (id != 0) {
                    val view = act.findViewById<View>(id)
                    if (view is ViewGroup && view.isAttachedToWindow) return view
                }
            } catch (_: Throwable) {}
        }

        for (field in listOf("H", "G")) {
            val view = try { findFieldValue(act, field) as? ViewGroup } catch (_: Throwable) { null }
            if (view?.javaClass?.name == "com.dragon.read.widget.BottomTabFrameLayout") return view
        }

        fun walk(view: View?, depth: Int = 0): ViewGroup? {
            if (view == null || depth > 18) return null
            if (view is ViewGroup) {
                if (view.javaClass.name == "com.dragon.read.widget.BottomTabFrameLayout") return view
                for (i in 0 until view.childCount) {
                    val found = walk(view.getChildAt(i), depth + 1)
                    if (found != null) return found
                }
            }
            return null
        }
        return walk(act.window.decorView)
    }

    private fun findShoppingTabView(root: ViewGroup): View? {
        val matches = mutableListOf<TextView>()
        fun collectMallLabels(view: View?, depth: Int) {
            if (view == null || depth > 15 || matches.size >= 3) return
            if (view is TextView &&
                view.text?.toString()?.trim()?.replace(" ", "") == "商城") {
                matches.add(view)
                return
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    collectMallLabels(view.getChildAt(i), depth + 1)
                }
            }
        }
        collectMallLabels(root, 0)
        if (matches.isEmpty()) return null

        val otherNames = setOf("首页", "剧场", "我的", "赚钱")
        for (match in matches) {
            val location = IntArray(2)
            try { match.getLocationOnScreen(location) } catch (_: Throwable) { continue }
            if (location[1] < match.resources.displayMetrics.heightPixels * 0.68f) continue

            var item: View = match
            for (level in 0 until 8) {
                val parent = item.parent as? ViewGroup ?: break
                val siblings = (0 until parent.childCount).mapNotNull { parent.getChildAt(it) }
                if (siblings.size in 3..7 &&
                    siblings.count { child -> otherNames.any { hasExactText(child, it) } } >= 2 &&
                    siblings.count { child -> hasExactText(child, "商城") } == 1) {
                    // The item contains only "商城"; the siblings contain other tabs.
                    return item
                }
                if (parent === root) break
                item = parent
            }
        }
        return null
    }

    private fun isKnownShoppingTabView(view:View?):Boolean=view!=null && shoppingTabClaims.owns(view)

    private fun isWithinShoppingTab(view: View?): Boolean {
        var node = view
        repeat(12) {
            if (node == null) return false
            if (isKnownShoppingTabView(node)) return true
            node = node?.parent as? View
        }
        return false
    }

    fun restoreShoppingTabViews() {
        val count=shoppingTabClaims.restoreAll()
        if(count>0)LogUtil.info("商城导航已恢复: "+count)
    }

    private fun enforceShoppingTabHidden(act: Activity?) {
        if (!isShoppingMallDisabled()) {
            if(shoppingTabClaims.active())restoreShoppingTabViews()
            return
        }
        if (act?.javaClass?.name != MAIN_TAB_ACTIVITY || act.isFinishing) return
        try {
            val root = findMallBottomBarRoot(act) ?: return
            val item = findShoppingTabView(root) ?: return
            val changed=item.visibility!=View.GONE
            shoppingTabClaims.hide(item)
            if(changed) {
                LogUtil.info("首页仅隐藏商城 Tab, parent=" +
                    (item.parent as? View)?.javaClass?.name)
                LogUtil.incr("shoppingTabHide")
            }
        } catch (e: Throwable) {
            LogUtil.warn("商城 Tab 隐藏失败: " + e.message)
        }
    }

    fun scanShoppingTabIfNeeded(act: Activity?, force: Boolean = false) {
        if (!isShoppingMallDisabled()) {
            restoreShoppingTabViews()
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now < gNextShoppingTabScanAt) return
        gNextShoppingTabScanAt = now + 850L
        enforceShoppingTabHidden(act)
    }

    fun isShoppingActivityIntent(intent: Intent?): Boolean =
        intent?.component?.className == SHOP_ACTIVITY

    // Mini-player activation uses only a confirmed native video rendering host.
    // Never remove or resize the whole feed holder or the bottom tabs.
    private var gMiniTouchStartTab: String? = null
    private var gMiniTouchStartAt: Long = -1L
    private var gMiniTouchStartX: Float = 0f
    private var gMiniTouchStartY: Float = 0f

    /**
     * Home tabs sometimes handle MotionEvent directly instead of calling
     * View.performClick(). Observe Activity.dispatchTouchEvent before native
     * handling and resolve the bottom tab from its exact on-screen labels.
     */
    private fun nativeTabFromTouch(act: Activity, rawX: Float, rawY: Float): String? {
        if (act.javaClass.name != MAIN_TAB_ACTIVITY) return null
        val bar = findMallBottomBarRoot(act) ?: return null
        val origin = IntArray(2)
        try { bar.getLocationOnScreen(origin) } catch (_: Throwable) { return null }
        if (bar.width < dp(act, 180f) || bar.height < dp(act, 32f) ||
            rawX < origin[0] || rawX > origin[0] + bar.width ||
            rawY < origin[1] || rawY > origin[1] + bar.height) return null

        val labeled=ArrayList<Pair<String,Float>>()
        val loc=IntArray(2)
        for((view,label) in NativeNavigationIndex.visibleLabels(bar))runCatching {
            view.getLocationOnScreen(loc)
            labeled.add(label to (loc[0]+view.width/2f))
        }
        val closest = labeled.minByOrNull { kotlin.math.abs(it.second - rawX) } ?: return null
        val slotWidth = bar.width.toFloat() / labeled.size.coerceAtLeast(3)
        if (kotlin.math.abs(closest.second - rawX) > slotWidth * 0.8f) return null
        return closest.first
    }

    fun observeNativeTabTouch(
        ev: android.view.MotionEvent?, act: Activity?,
    ) {
        val activity = act ?: return
        if (!gMasterOn || (!gMiniPlayerOn && !InAppPlaybackContinuity.enabled) || ev == null ||
            activity.javaClass.name != MAIN_TAB_ACTIVITY) return
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                gMiniTouchStartTab = nativeTabFromTouch(activity, ev.rawX, ev.rawY)
                gMiniTouchStartAt = ev.downTime
                gMiniTouchStartX = ev.rawX
                gMiniTouchStartY = ev.rawY
                if (gMiniTouchStartTab != null) {
                    LogUtil.info("应用内小窗: 底部 Tab 触摸开始=" + gMiniTouchStartTab)
                    LogUtil.incr("inAppMiniTabTouchDown")
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                val tab = gMiniTouchStartTab
                gMiniTouchStartTab = null
                if (tab != null && ev.downTime == gMiniTouchStartAt &&
                    kotlin.math.abs(ev.rawX - gMiniTouchStartX) < dp(activity, 24f) &&
                    kotlin.math.abs(ev.rawY - gMiniTouchStartY) < dp(activity, 24f) &&
                    nativeTabFromTouch(activity, ev.rawX, ev.rawY) == tab) {
                    beforeNativeTabAction(activity, tab, "native-touch")
                }
            }
            android.view.MotionEvent.ACTION_CANCEL,
            android.view.MotionEvent.ACTION_POINTER_DOWN -> gMiniTouchStartTab = null
        }
    }

    private fun nativeTabAction(view: View?): String? {
        val act = gCurrentActivity ?: return null
        if (act.javaClass.name != MAIN_TAB_ACTIVITY || view == null) return null
        val bottom = findMallBottomBarRoot(act) ?: return null
        val labels = listOf("首页", "剧场", "商城", "赚钱", "我的")
        var current: View = view
        var depth = 0
        while (current !== bottom && depth++ < 16) {
            val parent = current.parent as? ViewGroup ?: break
            if (parent.childCount in 3..7) {
                val distinctLabels = labels.count { name ->
                    (0 until parent.childCount).any { idx ->
                        hasExactText(parent.getChildAt(idx), name)
                    }
                }
                if (distinctLabels >= 2) {
                    return labels.firstOrNull { hasExactText(current, it) }
                }
            }
            current = parent
        }
        return null
    }

    fun nativeTabClickForLabel(act: Activity, label: String): View? {
        val root = findMallBottomBarRoot(act) ?: return null
        val match = mutableListOf<View>()
        fun scan(view: View?, depth: Int) {
            if (view == null || depth > 15) return
            if (view is TextView && view.text?.toString()?.trim() == label) {
                match.add(view)
                return
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) {
                scan(view.getChildAt(i), depth + 1)
            }
        }
        scan(root, 0)
        for (labelView in match) {
            var target: View = labelView
            repeat(7) {
                if (target.isClickable && target !== root) return target
                val parent = target.parent as? View ?: return@repeat
                if (parent === root) return@repeat
                target = parent
            }
        }
        return null
    }

    private fun beforeNativeTabClick(view: View?) {
        val act = gCurrentActivity ?: return
        val direct = nativeTabAction(view)
        val centerTab = if (direct == null && view != null) {
            val loc = IntArray(2)
            try {
                view.getLocationOnScreen(loc)
                nativeTabFromTouch(act, loc[0] + view.width / 2f,
                    loc[1] + view.height / 2f)
            } catch (_: Throwable) { null }
        } else direct
        if (centerTab != null) beforeNativeTabAction(act, centerTab, "performClick")
    }

    private fun beforeNativeTabAction(act: Activity, tab: String, source: String) {
        if (gMasterOn && InAppPlaybackContinuity.enabled &&
            (tab != "商城" || !isShoppingMallDisabled())) InAppPlaybackContinuity.beforeTab(act,tab)
    }

    private val mainBottomNavLabels=NativeNavigationIndex.labels

    private fun isMainBottomNavContainer(v: View?): Boolean {
        if (keepNativeNavigation()) return false
        if (gPkg != TargetNames.CN_PACKAGE || v !is ViewGroup || !isInsideCurrentActivityDecor(v)) return false
        synchronized(gKnownMainBottomNavViews) { if (gKnownMainBottomNavViews.containsKey(v)) return true }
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
        val labels = collectUiTexts(v, 5).map { it.trim() }.toSet()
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

    private fun isKnownMainBottomNav(v: View?): Boolean = if (v == null) false else
        synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews.containsKey(v) }

    private fun shouldCollapseControl(v: View?): Boolean {
        if (v == null) return false
        val idName = viewEntryName(v)

        if (idName == "iu1" || idName == "is7") return true
        if (isKnownFullSeriesEntry(v) || isHomeFullSeriesEntry(v)) return true
        if (isNativeMainBottomFrame(v) || isNativeVideoFeedBottomMask(v)) return true
        if (isKnownBottomBackdrop(v) || isHomeBottomBackdropMarker(v)) return true
        return isMainBottomNavContainer(v)
    }

    private fun installSeriesToolbarLayoutGuard(v: View?) {
        if (gNames.seriesToolbarProfile == "none" || v !is ViewGroup) return
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return
        try { if (v.id > 0) return } catch (_: Throwable) {}
        synchronized(gSeriesGuardedViews) {
            if (gSeriesGuardedViews.containsKey(v)) return
            gSeriesGuardedViews[v] = true
        }
        try {
            v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) return@addOnLayoutChangeListener
                val kind = seriesToolbarKind(view)
                if (kind != 0) rememberSeriesToolbar(view, kind)
                if (kind != 0 && view.visibility == View.VISIBLE) {

                    setModuleVisibility(view, View.INVISIBLE)
                    LogUtil.incr("seriesLayoutGuardHide")
                }
            }
        } catch (_: Throwable) {}
    }

    private fun toolbarGuardMask():Int =
        if(gMasterOn && gPlayerOn && gNames.seriesToolbarProfile!="none")LegacyUiRules.TOOLBAR_GUARD else 0

    private fun seriesToolbarKind(v: View?): Int {
        if (gNames.seriesToolbarProfile == "none" || v !is ViewGroup) return 0
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return 0

        if (!isInsideCurrentActivityDecor(v)) return 0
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

        when (gNames.seriesToolbarProfile) {
            "auto" -> {
                val act = gCurrentActivity
                if (act?.javaClass?.name !=
                    "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
                    return 0
                val loc = IntArray(2)
                try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return 0 }
                val screenHeight = act.resources.displayMetrics.heightPixels
                val validShape = heightDp in 33f..58f &&
                    widthRatio >= 0.82f && v.childCount in 2..16
                if (!validShape) return 0
                val labels = collectUiTexts(v, 4).map { it.replace(" ", "") }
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

    private fun rememberSeriesToolbar(v: View?, kind: Int) {
        if (v == null || kind == 0) return
        synchronized(gKnownSeriesToolbars) { gKnownSeriesToolbars[v] = kind }
    }

    private fun knownSeriesToolbarSnapshot(): List<Pair<View, Int>> = synchronized(gKnownSeriesToolbars) {
        gKnownSeriesToolbars.entries.mapNotNull { (view, kind) ->
            if (view.windowToken != null || view.isAttachedToWindow) Pair(view, kind) else null
        }
    }

    private fun hideSeriesToolbarView(v: View?) {
        if (v == null || !gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) return
        val kind = seriesToolbarKind(v)
        if (kind == 0) return
        rememberSeriesToolbar(v, kind)
        try {
            if(v.visibility==View.VISIBLE || ViewMutationRegistry.desired(v)==View.VISIBLE) {

                setModuleVisibility(v,View.INVISIBLE)
                LogUtil.incr(if (kind == 1) "seriesTopHide" else "seriesBottomHide")
            }
        } catch (_: Throwable) {}
    }


    private inline fun <T> internalViewMutation(block: () -> T): T {
        val old = gInternalViewMutation.get() == true
        gInternalViewMutation.set(true)
        return try { block() } finally { gInternalViewMutation.set(old) }
    }

    private fun setModuleVisibility(v:View,visibility:Int) {
        legacyViews.hide(v,visibility)
    }

    private fun blindView(v: View?) {
        if (v == null || !gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        try {

            if(v.visibility!=View.VISIBLE && ViewMutationRegistry.desired(v)!=View.VISIBLE)return
            val before=v.visibility

            val collapse=shouldCollapseControl(v)
            setModuleVisibility(v,if(collapse)View.GONE else View.INVISIBLE)
            if(before!=v.visibility) {
                if(collapse) {
                    ViewLayoutMutation.ensureLayout(v,true)
                    LogUtil.incr("collapseControl")
                }
                LogUtil.incr("blindOK")
            }
        } catch (_: Exception) {}
    }

    private fun restoreView(v:View?) { if(v!=null)legacyViews.restore(v) }

    fun restoreAllSavedViews() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { mainHandler.post { restoreAllSavedViews() };return }
        restoreFeedViewportBottomMargins(clear=true)
        val count=legacyViews.restoreAll()
        synchronized(gForcedShortMaskVisibility) { gForcedShortMaskVisibility.clear() }
        synchronized(gCleanMaskViews) { gCleanMaskViews.clear() }
        if(count>0)LogUtil.info("restore saved views: "+count)
    }
    private fun forceOnePauseRestoreView(v: View?) {
        if(v==null || ViewMutationRegistry.owns(v))return
        try {
            synchronized(gPauseForcedStates) {
                if (!gPauseForcedStates.containsKey(v)) {
                    gPauseForcedStates[v] = PauseForcedState(
                        v.visibility, v.alpha, v.translationX, v.translationY,
                    )
                }
            }
            internalViewMutation {
                // Release of playback cleanup must not resurrect a view
                // still hidden by unrelated ad/mall/native cleanup.
                if(!ViewMutationRegistry.owns(v))v.visibility=View.VISIBLE
                v.alpha = 1f
                v.translationX = 0f
                v.translationY = 0f
            }
            v.requestLayout()
        } catch (_: Throwable) {}
    }

    private fun scanTreePauseRestore(v: View?) {
        if (v == null) return
        try {
            if (v.id > 0 && gPauseRestoreIdSet.contains(v.id)) {
                forceOnePauseRestoreView(v)
            }
        } catch (_: Throwable) {}
        if (v is ViewGroup) for (i in 0 until v.childCount) scanTreePauseRestore(v.getChildAt(i))
    }

    private fun forcePauseEpisodeSelector(root: View?) {
        if (root == null) return
        if (root is TextView) {
            val text = try { SeriesEpisodeLabel.nativeText(root).trim() } catch (_: Throwable) { "" }
            val hit = text.contains("选集") || text.equals("Episodes", true) || text.startsWith("Episode", true)
            if (hit) {
                forceOnePauseRestoreView(root)

                var node: View? = root.parent as? View
                var depth = 0
                var candidate: View? = null
                while (node != null && depth++ < 4) {
                    if (node is ViewGroup && node.width > 0 && node.height > 0) {
                        val density = try { node.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
                        val h = node.height / density
                        if (h in 30f..64f) { candidate = node; break }
                    }
                    node = node.parent as? View
                }
                if (candidate != null) {
                    forceOnePauseRestoreView(candidate)
                    rememberSeriesToolbar(candidate, 2)
                }
            }
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) forcePauseEpisodeSelector(root.getChildAt(i))
    }

    private fun forcePauseRightAgencyTree(agency: Any) {
        val rightRoot = findFieldValue(agency, "p") as? View ?: return
        forceOnePauseRestoreView(rightRoot)
        scanTreePauseRestore(rightRoot)

        val decor = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null }
        var node = rightRoot.parent as? View
        var depth = 0
        while (node != null && depth++ < 3) {
            if (node === decor) break
            val suppressed = try {
                node.visibility != View.VISIBLE ||
                    node.alpha < 0.99f ||
                    java.lang.Math.abs(node.translationX) > 1f ||
                    java.lang.Math.abs(node.translationY) > 1f
            } catch (_: Throwable) { false }
            if (suppressed) forceOnePauseRestoreView(node)
            node = node.parent as? View
        }
    }

    private fun forcePauseRestoreControls() {
        if (!gMasterOn || !gRestoreControlsOnPause || !gVideoPaused) return
        if(UiWorkBudget.busy()) { requestFullScan();return }

        if (gPlayerOn) {
            for ((toolbar, _) in knownSeriesToolbarSnapshot()) {
                if (isInsideCurrentActivityDecor(toolbar)) forceOnePauseRestoreView(toolbar)
            }
            val decor = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null }
            forcePauseEpisodeSelector(decor)
        }

        if (gControlOn) {
            for (root in collectAllWindows()) scanTreePauseRestore(root)

            for (agency in rightViewAgencySnapshot()) {
                try {
                    forcePauseRightAgencyTree(agency)
                } catch (_: Throwable) {}
            }
        }
    }

    private fun restorePauseForcedViews() {
        val entries = synchronized(gPauseForcedStates) {
            val copy = gPauseForcedStates.entries.map { Pair(it.key, it.value) }
            gPauseForcedStates.clear()
            copy
        }
        for ((v, state) in entries) {
            try {
                internalViewMutation {
                    if(!ViewMutationRegistry.owns(v) && v.visibility==View.VISIBLE)v.visibility=state.visibility
                    if(v.alpha==1f)v.alpha=state.alpha
                    if(v.translationX==0f)v.translationX=state.translationX
                    if(v.translationY==0f)v.translationY=state.translationY
                }
                v.requestLayout()
            } catch (_: Throwable) {}
        }
        if (entries.isNotEmpty()) LogUtil.info("pause restore temporary states restored: ${entries.size}")
    }

    private fun isRedGuoAd(v: View?): Boolean {
        if (v == null) return false
        try { if (v is TextView && (v.text?.toString() ?: "").contains("红果")) return true } catch (_: Exception) {}
        if (v is ViewGroup) for (i in 0 until v.childCount) if (isRedGuoAd(v.getChildAt(i))) return true
        return false
    }
    private fun applyQuickRule(v:View):Boolean {
        if(isNativeMainBottomFrame(v))collapseNativeMainBottomFrame(v)
        else if(isNativeVideoFeedBottomMask(v))collapseNativeVideoFeedBottomMask(v)
        else if(isHomeBottomBackdropMarker(v))collapseHomeBottomBackdrop(v)
        else if(isKnownBottomBackdrop(v) || isMainBottomNavContainer(v) || quickMatch(v))blindView(v)
        else return false
        return true
    }
    private fun activeLegacyMask():Int {
        if(!gMasterOn)return 0
        val clean=!(gRestoreControlsOnPause && gVideoPaused)
        return (if(clean && gControlOn)LegacyUiRules.QUICK else 0) or
            (if(gRefreshOff)LegacyUiRules.REFRESH else 0) or
            (if(clean && gPlayerOn)LegacyUiRules.TOOLBAR else 0) or
            (if(clean && gProgressOff)LegacyUiRules.PROGRESS else 0)
    }
    private fun scanLegacyRules(root:View?,mask:Int,limit:Int=Int.MAX_VALUE):Boolean {
        if(root==null || mask==0)return true
        val apply:(View,Int)->Int={ node,active->
            var matched=0
            // Unlike a hide rule, guard registration must descend even if a
            // parent matched a separate cleanup rule.
            if(active and LegacyUiRules.TOOLBAR_GUARD!=0)installSeriesToolbarLayoutGuard(node)
            if(active and LegacyUiRules.QUICK!=0 && applyQuickRule(node))matched=matched or LegacyUiRules.QUICK
            if(active and LegacyUiRules.TOOLBAR!=0 && seriesToolbarKind(node)!=0) {
                hideSeriesToolbarView(node);matched=matched or LegacyUiRules.TOOLBAR
            }
            if(active and LegacyUiRules.PROGRESS!=0 && isProgressBar(node)) {
                if(node.visibility==View.VISIBLE || ViewMutationRegistry.desired(node)==View.VISIBLE) {
                    setModuleVisibility(node,View.GONE);LogUtil.incr("progressHide")
                }
                matched=matched or LegacyUiRules.PROGRESS
            }
            if(active and LegacyUiRules.REFRESH!=0 && isRefreshAccessoryContainer(node)) {
                hideRefreshAccessory(node);matched=matched or LegacyUiRules.REFRESH
            }
            matched
        }
        val index=UiTraversalEngine.current()
        return if(index!=null)LegacyUiRules.walkChildren(root,mask,index::direct,limit,apply)
            else LegacyUiRules.walkIndexed(root,mask,{ node->(node as? ViewGroup)?.childCount ?: 0 },
                { node,i->(node as? ViewGroup)?.getChildAt(i) },limit,apply)
    }
    private fun scanTreeQuick(v:View?) {
        if(gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused))
            scanLegacyRules(v,LegacyUiRules.QUICK)
    }
    private fun restoreAllControls() {
        mainHandler.post {
            restoreFeedViewportBottomMargins(clear = false)
            restoreShortVideoNativeControls()
            restoreKnownLegacyViews(false)

            if (gRestoreControlsOnPause && gVideoPaused) forcePauseRestoreControls()
        }
    }

    private fun registerShortVideoHolder(holder:Any?,playbackState:Int?=null) {
        gShortVideoHolders.touch(holder) { previous->playbackState ?: previous ?: 0 }
    }
    private fun shortVideoHolderSnapshot()=gShortVideoHolders.snapshot()

    private fun findFieldValue(instance: Any, fieldName: String): Any? =
        ContractResolver.legacyReadField(instance,fieldName)

    private fun registerRightViewAgency(agency:Any?) { gRightViewAgencies.touch(agency) { Unit } }
    private fun rightViewAgencySnapshot()=gRightViewAgencies.instances()
    fun registerShortSeriesFragment(fragment:Any?) { gShortSeriesFragments.touch(fragment) { Unit } }
    private fun shortSeriesFragmentSnapshot()=gShortSeriesFragments.instances()

    private fun activityFromFragment(fragment: Any?): Activity? {
        if (fragment == null) return null
        return try {
            fragment.javaClass.getMethod("getActivity").invoke(fragment) as? Activity
        } catch (_: Throwable) { null }
    }

    private fun shortVideoHolderRoot(holder: Any): View? {
        try {
            val root = holder.javaClass.getMethod("getRootView").invoke(holder) as? View
            if (root != null) return root
        } catch (_: Throwable) {}
        return findFieldValue(holder, "itemView") as? View
    }

    private fun isShortVideoHolderVisible(holder: Any): Boolean {
        val root = shortVideoHolderRoot(holder) ?: return false
        return try {
            if (!root.isShown || root.windowToken == null || root.width <= 0 || root.height <= 0) return false
            val visible = Rect()
            if (!root.getGlobalVisibleRect(visible)) return false
            val visibleArea = visible.width().toLong() * visible.height().toLong()
            val totalArea = root.width.toLong() * root.height.toLong()
            visibleArea * 4L >= totalArea
        } catch (_: Throwable) { false }
    }

    private fun detectPausedFromShortVideoHolders(): Boolean? {
        for ((holder, state) in shortVideoHolderSnapshot().asReversed()) {
            if (!isShortVideoHolderVisible(holder)) continue
            when (state) {
                1 -> return false
                2 -> return true
            }
            try {
                val playing = holder.javaClass.getMethod("isVideoPlaying").invoke(holder) as? Boolean
                if (playing == true) return false
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun shouldForceShortVideoCleanMask(): Boolean {
        return gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)
    }

    private fun rememberAndForceShortVideoMaskInvisible(holder: Any) {
        try {
            val mask = findFieldValue(holder, gNames.shortMaskField) as? View ?: return
            if (mask.visibility != View.VISIBLE) return
            synchronized(gForcedShortMaskVisibility) {
                if (!gForcedShortMaskVisibility.containsKey(mask)) {
                    gForcedShortMaskVisibility[mask] = true
                }
            }

            synchronized(gCleanMaskViews) { gCleanMaskViews[mask] = true }
            setModuleVisibility(mask, View.INVISIBLE)
            LogUtil.incr("shortMaskDirectFallback")
        } catch (e: Throwable) {
            LogUtil.warn("force short-video mask invisible failed: ${holder.javaClass.name}: $e")
        }
    }

    private fun restoreForcedShortVideoMask(holder: Any) {
        try {
            val mask = findFieldValue(holder, gNames.shortMaskField) as? View ?: return
            val owned=synchronized(gForcedShortMaskVisibility) { gForcedShortMaskVisibility.remove(mask) }==true
            if(!owned)return
            synchronized(gCleanMaskViews) { gCleanMaskViews.remove(mask) }
            restoreView(mask)
            LogUtil.incr("shortMaskDirectRestore")
        } catch (e: Throwable) {
            LogUtil.warn("restore short-video mask failed: ${holder.javaClass.name}: $e")
        }
    }

    private fun setOneShortVideoMaskClear(holder: Any, clear: Boolean) {
        try {

            if (clear) rememberAndForceShortVideoMaskInvisible(holder)
            else restoreForcedShortVideoMask(holder)
        } catch (e: Throwable) {
            LogUtil.warn("set short-video mask clear=$clear failed: ${holder.javaClass.name}: $e")
        }
    }

    private fun syncShortVideoMasks() {
        val holders = shortVideoHolderSnapshot().asReversed()
        if (shouldForceShortVideoCleanMask()) {
            var handledVisibleHolder = false
            for ((holder, _) in holders) {
                if (!isShortVideoHolderVisible(holder)) continue
                setOneShortVideoMaskClear(holder, true)
                handledVisibleHolder = true
            }

            if (!handledVisibleHolder) holders.firstOrNull()?.first?.let {
                setOneShortVideoMaskClear(it, true)
            }
            return
        }

        if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) {
            for ((holder, _) in holders) restoreForcedShortVideoMask(holder)
        }
    }

    private fun registerCnHomeFragment(fragment:Any?) {
        if(gPkg==TargetNames.CN_PACKAGE)gCnHomeFragments.touch(fragment) { Unit }
    }
    private fun cnHomeFragmentSnapshot()=gCnHomeFragments.instances()

    private fun forceCnHomeFragmentMaskInvisible(fragment: Any) {
        if (gPkg != "com.phoenix.read" || !shouldForceShortVideoCleanMask()) return
        try {
            val fieldName = gNames.homeFragmentMaskField
            if (fieldName.isBlank()) return
            val mask = findFieldValue(fragment, fieldName) as? View ?: return
            if (mask.visibility != View.VISIBLE) return

            synchronized(gCleanMaskViews) { gCleanMaskViews[mask] = true }
            setModuleVisibility(mask, View.INVISIBLE)
            LogUtil.incr("homeFragmentMaskHide")
        } catch (e: Throwable) {
            LogUtil.warn("home fragment mask hide failed: $e")
        }
    }

    private fun syncCnHomeFragmentMasks() {
        if (gPkg != "com.phoenix.read" || !shouldForceShortVideoCleanMask()) return
        for (fragment in cnHomeFragmentSnapshot().asReversed()) {
            forceCnHomeFragmentMaskInvisible(fragment)
        }
    }

    private fun setOneShortVideoControlsVisible(holder: Any, visible: Boolean) {
        if (!visible) return
        var managerHandled = false
        try {
            val cleanScreenManager = findFieldValue(holder, gNames.shortCleanManagerField)
            if (cleanScreenManager != null) {
                cleanScreenManager.javaClass.getDeclaredMethod("b", Boolean::class.java).apply {
                    isAccessible = true
                }.invoke(cleanScreenManager, false)
                managerHandled = true
            }
        } catch (e: Throwable) {
            LogUtil.warn("exit short-video clean screen failed: $e")
        }

        try {
            holder.javaClass.getMethod(gNames.shortControlsMethod, Boolean::class.java, Boolean::class.java)
                .invoke(holder, false, true)
        } catch (e: Throwable) {
            if (!managerHandled) {
                LogUtil.warn("show short-video controls failed: ${holder.javaClass.name}: $e")
            }
        }
    }

    fun restoreShortVideoNativeControls() {
        val holders = shortVideoHolderSnapshot().asReversed()
        var restoredVisibleHolder = false
        for ((holder, _) in holders) {
            if (!isShortVideoHolderVisible(holder)) continue
            setOneShortVideoControlsVisible(holder, true)
            restoreForcedShortVideoMask(holder)
            shortVideoHolderRoot(holder)?.requestLayout()
            restoredVisibleHolder = true
        }

        if (!restoredVisibleHolder) holders.firstOrNull()?.first?.let {
            setOneShortVideoControlsVisible(it, true)
            restoreForcedShortVideoMask(it)
        }
    }

    private fun registerVideoToolbarLayer(layer:Any?) {
        if(layer==null)return
        val added=gVideoToolbarLayers.touch(layer) { Unit }
        if(added)LogUtil.info("video layer registered: "+layer.javaClass.name)
        if(added && gMasterOn && gRestoreControlsOnPause && gVideoPaused)
            mainHandler.post { setOneVideoToolbarVisible(layer,true) }
    }
    private fun videoToolbarLayerSnapshot()=gVideoToolbarLayers.instances()
    private fun registerToolbarBaseLayer(layer:Any?) { gToolbarBaseLayers.touch(layer) { Unit } }
    private fun toolbarBaseLayerSnapshot()=gToolbarBaseLayers.instances()

    private fun setToolbarBaseVisible(visible: Boolean) {
        for (layer in toolbarBaseLayerSnapshot()) {
            try {
                var type: Class<*>? = layer.javaClass
                var method: java.lang.reflect.Method? = null
                while (type != null && method == null) {
                    method = try { type.getDeclaredMethod("a", Boolean::class.java) } catch (_: Throwable) { null }
                    type = type.superclass
                }
                method?.apply { isAccessible = true }?.invoke(layer, visible)
            } catch (_: Throwable) {}
        }
    }

    private fun setOneVideoToolbarVisible(layer: Any, visible: Boolean) {
        try {
            when (layer.javaClass.name) {
                "com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed" ->
                    layer.javaClass.getDeclaredMethod(gNames.fixedToolbarShowMethod, Boolean::class.java).apply { isAccessible = true }.invoke(layer, visible)
                "com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer" ->
                    layer.javaClass.getDeclaredMethod(gNames.customizeToolbarShowMethod, Boolean::class.java).apply { isAccessible = true }.invoke(layer, visible)
            }
        } catch (e: Throwable) {
            LogUtil.warn("set video toolbar visible=$visible failed: ${layer.javaClass.name}: $e")
        }
    }

    fun setVideoToolbarsVisible(visible: Boolean) {
        mainHandler.post {
            for (layer in videoToolbarLayerSnapshot()) {
                setOneVideoToolbarVisible(layer, visible)

                if (visible && layer.javaClass.name == "com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer") {
                    try {
                        layer.javaClass.getDeclaredMethod(
                            gNames.customizeToolbarApplyMethod,
                            Boolean::class.java,
                            Boolean::class.java,
                            Boolean::class.java,
                        ).apply { isAccessible = true }.invoke(layer, true, false, false)
                    } catch (_: Throwable) {}
                }
            }
            setToolbarBaseVisible(visible)
        }
    }

    private fun detectPausedFromVideoLayers(): Boolean? {

        for (layer in videoToolbarLayerSnapshot().asReversed()) {
            try {
                val inquirer = layer.javaClass.getMethod("getVideoStateInquirer").invoke(layer) ?: continue
                val paused = inquirer.javaClass.getMethod("isPaused").invoke(inquirer) as? Boolean ?: false
                if (paused) return true
                val playing = inquirer.javaClass.getMethod("isPlaying").invoke(inquirer) as? Boolean ?: false
                if (playing) return false
            } catch (_: Throwable) {}
        }
        return null
    }
    private data class PauseProbe(val owner:java.lang.ref.WeakReference<Activity>,val generation:Long,
        val reason:String,val fallback:Boolean?)
    private var pendingPauseProbe:PauseProbe?=null
    private val pauseProbeTask=Runnable {
        val probe=pendingPauseProbe ?: return@Runnable
        pendingPauseProbe=null
        if(probe.owner.get()!==gCurrentActivity || probe.generation!=NativePlaybackSession.generation())return@Runnable
        val universal=TargetNames.isUniversal(gNames)
        val nativePaused=if(universal)NativePlaybackSession.pausedFor(gCurrentActivity) else null
        val shortState=if(!universal)detectPausedFromShortVideoHolders() else null
        val detected=if(universal)nativePaused else shortState ?: detectPausedFromVideoLayers() ?: probe.fallback
        if(detected!=null) {
            val source=if(nativePaused!=null)"verified-engine" else if(shortState!=null)"short-holder" else "layer"
            setVideoPaused(detected,probe.reason+"/"+source)
        } else LogUtil.warn("video state undetermined: "+probe.reason)
    }
    fun refreshVideoPauseState(reason:String,fallback:Boolean?=null) {
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) {
            mainHandler.post { refreshVideoPauseState(reason,fallback) };return
        }
        pendingPauseProbe=PauseProbe(java.lang.ref.WeakReference(gCurrentActivity),NativePlaybackSession.generation(),reason,fallback)
        if(!mainHandler.hasCallbacks(pauseProbeTask))mainHandler.postDelayed(pauseProbeTask,60L)
    }


    private var pauseUiOwner=java.lang.ref.WeakReference<Activity>(null)
    private var pauseUiPending=false
    private val pauseRestoreToken=Any()
    fun setVideoPaused(paused: Boolean, reason: String = "callback",force:Boolean=false) {
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) {
            val owner=java.lang.ref.WeakReference(gCurrentActivity)
            val epoch=NativePlaybackSession.generation()
            mainHandler.post {
                if(owner.get()===gCurrentActivity && epoch==NativePlaybackSession.generation())setVideoPaused(paused,reason,force)
            };return
        }
        val changed=lastAppliedPause!=paused
        lastAppliedPause=paused

        if (!gMasterOn || !gRestoreControlsOnPause) return
        val owner=gCurrentActivity
        val ownerChanged=pauseUiOwner.get()!==owner
        if(!changed && !ownerChanged && !force)return
        mainHandler.removeCallbacksAndMessages(pauseRestoreToken)
        pauseUiOwner=java.lang.ref.WeakReference(owner)
        if(UiWorkBudget.busy()) { pauseUiPending=true;requestFullScan(); return }
        pauseUiPending=false
        if (paused) {
            restoreAllControls()
            restoreNativeBottomWindowColor(gCurrentActivity)
            setVideoToolbarsVisible(true)
            forcePauseRestoreControls()

            val pauseRestoreDelays = if (gNames.profileId == "CN-7.3.2.32") {
                longArrayOf(120L, 360L, 720L)
            } else {
                longArrayOf(120L, 360L)
            }
            val epoch=NativePlaybackSession.generation()
            val ref=java.lang.ref.WeakReference(owner)
            val now=android.os.SystemClock.uptimeMillis()
            for(delay in pauseRestoreDelays)mainHandler.postAtTime({
                if(gMasterOn && gRestoreControlsOnPause && gVideoPaused &&
                    ref.get()===gCurrentActivity && epoch==NativePlaybackSession.generation()) {
                    restoreAllControls()
                    setVideoToolbarsVisible(true)
                    forcePauseRestoreControls()
                }
            },pauseRestoreToken,now+delay)
            if (changed) LogUtil.info("video paused: restore controls, reason=$reason")
        } else {
            restorePauseForcedViews()
            if (gPlayerOn) setVideoToolbarsVisible(false)
            mainHandler.post { scanAllWindows() }
            if (changed) LogUtil.info("video resumed: hide controls, reason=$reason")
        }
    }
    fun reconcilePauseRestore() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { mainHandler.post { reconcilePauseRestore() };return }
        if(!gMasterOn || !gRestoreControlsOnPause) {
            mainHandler.removeCallbacksAndMessages(pauseRestoreToken)
            pauseUiPending=false
            pauseUiOwner.clear()
            restorePauseForcedViews()
        } else setVideoPaused(gVideoPaused,"settings-reconcile",force=true)
    }
    private fun restoreKnownLegacyViews(clean:Boolean) {
        val views=legacyViews.snapshot()
        for(v in views) {
            if(!v.isAttachedToWindow)continue
            val toolbar=seriesToolbarKind(v)!=0
            val progress=isProgressBar(v)
            // Do not steal views still owned by another active cleanup role.
            val controls=quickMatch(v) || isKnownMainBottomNav(v) || isKnownFullSeriesEntry(v) || isKnownBottomBackdrop(v)
            if(gMasterOn && gRefreshOff && synchronized(gKnownRefreshAccessoryViews) { gKnownRefreshAccessoryViews.containsKey(v) })continue
            if(clean && ((gControlOn && controls) || (gPlayerOn && toolbar) || (gProgressOff && progress)))continue
            if((controls && !isRedGuoAd(v)) || toolbar || progress)restoreView(v)
        }
    }
    private fun scanTreeRestore(v:View?) {
        if(v==null)return
        // Restore only owned views, not every descendant of a recycled cell.
        val views=legacyViews.snapshot()
        for(node in views) {
            var cursor:View?=node
            while(cursor!=null && cursor!==v)cursor=cursor.parent as? View
            if(cursor!==v)continue
            if((quickMatch(node) || isKnownMainBottomNav(node) || isKnownFullSeriesEntry(node) || isKnownBottomBackdrop(node)) &&
                !isRedGuoAd(node) && !(gMasterOn && !(gRestoreControlsOnPause && gVideoPaused) &&
                    ((gPlayerOn && seriesToolbarKind(node)!=0) || (gProgressOff && isProgressBar(node)))))restoreView(node)
        }
    }

    private val progressPages=setOf("com.dragon.read.pages.main.MainFragmentActivity",
        "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
    private fun isProgressBar(v: View?): Boolean {
        if (v == null) return false
        try { val id = v.id; if (id > 0 && gProgressIdSet.contains(id)) return true } catch (_: Exception) {}
        try { if (v.javaClass.name == gNames.progressBar) return true } catch (_: Exception) {}
        if (!TargetNames.isUniversal(gNames)) return false
        val activity = gCurrentActivity ?: return false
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
    fun collectAllWindows(): MutableList<View> {
        val roots = mutableListOf<View>()
        try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val instance = wmgClass.getMethod("getInstance").invoke(null)
            val mViewsField = wmgClass.getDeclaredField("mViews")
            mViewsField.isAccessible = true
            val mViews = mViewsField.get(instance) as? ArrayList<View>
            if (mViews != null) roots.addAll(mViews)
        } catch (_: Throwable) {

        }
        try {
            val decor = gCurrentActivity?.window?.decorView
            if (decor != null && roots.none { it === decor }) roots.add(decor)
        } catch (_: Throwable) {}
        return roots
    }
    private var mineScanPending = false
    private val mineCoalescedScan = Runnable {
        mineScanPending = false
        if(UiWorkBudget.busy()) { requestMineWindowScan();return@Runnable }
        scanMineUiIfNeeded()
    }
    fun requestMineWindowScan() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
        if (!MineUiCleaner.active() || !MineUiCleaner.isMain(gCurrentActivity) || mineScanPending) return
        mineScanPending = true
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.MINE_UI_SCAN,180L,mineCoalescedScan)
    }
    private fun scanMineUiIfNeeded(force: Boolean = false,roots:List<View>?=null) {
        if (!MineUiCleaner.active() || !MineUiCleaner.isMain(gCurrentActivity)) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now < gNextMineUiScanAt) return
        gNextMineUiScanAt = now + 750L
        UiTraversalEngine.scoped { MineUiCleaner.scan(gCurrentActivity,roots ?: collectAllWindows()) }
    }

    private val cleanupCoordinator by lazy {
        UiCleanupCoordinator(
            current={gCurrentActivity},
            full={performFullScan()},
            dirty={roots->scanDirtyRoots(roots)}
        )
    }
    private fun requestDirtyRoot(view:View?) {
        if(!gMasterOn || view==null)return
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) { requestFullScan();return }
        if(activeLegacyMask()==0 && toolbarGuardMask()==0 && !PlayerTimelineOverlay.active() && !PlayerControlCleaner.active()) {
            requestFullScan();return
        }
        cleanupCoordinator.requestDirty(view)
    }
    private fun scanDirtyRoots(roots:List<View>):Boolean {
        if(!gMasterOn)return false
        val started=android.os.SystemClock.uptimeMillis()
        var fallback=false
        val mask=activeLegacyMask() or toolbarGuardMask()
        for(view in roots) {
            if(!view.isAttachedToWindow || !isInsideCurrentActivityDecor(view)) { fallback=true;continue }
            gNames.hideIdNames.forEach { resolveEntryId(it,view) }
            gNames.progressIdNames.forEach { resolveEntryId(it,view,gProgressIdSet,"进度条资源") }
            if(!scanLegacyRules(view,mask,128))fallback=true
            PlayerTimelineOverlay.onViewAdded(view)
        }
        if(!fallback && !pauseUiPending && !(gRestoreControlsOnPause && gVideoPaused) &&
            PlayerControlCleaner.active() && FeatureFaultGuard.available("player-control-scan")) {
            val scoped=runCatching {
                PlayerControlCleaner.scanRight(gCurrentActivity,roots) { v->
                    legacyViews.owns(v) || isKnownShoppingTabView(v)
                }
            }.onFailure { LogUtil.warn("右侧增量清理失败 "+it.javaClass.simpleName) }.getOrDefault(false)
            if(scoped) {
                UiWorkBudget.record("dirty-right-controls",started)
                return false
            }
        }
        UiWorkBudget.record("dirty-subtrees",started)
        return fallback || PlayerControlCleaner.active() ||
            (MineUiCleaner.active() && MineUiCleaner.isMain(gCurrentActivity)) ||
            SeriesEpisodeLabel.active() || isShoppingMallDisabled()
    }
    fun requestFullScan()=cleanupCoordinator.requestFull()
    // Every caller, including pause, series-window and settings callbacks,
    // requests the same coalesced pass. There is no synchronous bypass.
    private fun scanAllWindows() { requestFullScan() }
    private fun performFullScan() {
        val scanStarted=android.os.SystemClock.uptimeMillis()
        FeatureFaultGuard.run("timeline-ui-scan") { PlayerTimelineOverlay.onUiScan(gCurrentActivity) }
        try {
            if (gCurrentActivity == null) return
            UiTraversalEngine.scoped { index->
            scanShoppingTabIfNeeded(gCurrentActivity)
            val allRoots=collectAllWindows()
            scanMineUiIfNeeded(roots=allRoots)
            index.nextPhase()
            val decor = gCurrentActivity!!.window.decorView
            gNames.hideIdNames.forEach { resolveEntryId(it, decor) }
            gNames.progressIdNames.forEach { resolveEntryId(it, decor, gProgressIdSet, "进度条资源") }
            resolvePauseRestoreIds(decor)
            if (allRoots.isEmpty() && decor != null) allRoots.add(decor)
            if(pauseUiPending) {
                pauseUiPending=false
                if(gMasterOn && gRestoreControlsOnPause) {
                    if(gVideoPaused) {
                        restoreFeedViewportBottomMargins(clear=false)
                        restoreShortVideoNativeControls()
                        restoreNativeBottomWindowColor(gCurrentActivity)
                        setVideoToolbarsVisible(true)
                        forcePauseRestoreControls()
                    } else {
                        restorePauseForcedViews()
                        if(gPlayerOn)setVideoToolbarsVisible(false)
                    }
                }
            }
            val clean=gMasterOn && !(gRestoreControlsOnPause && gVideoPaused)
            // A single traversal carries independent subtree rule masks.
            val mask=activeLegacyMask()
            val common=mask and LegacyUiRules.TOOLBAR.inv()
            val toolbar=(mask and LegacyUiRules.TOOLBAR) or toolbarGuardMask()
            val roots=allRoots.distinct()
            for(root in roots)scanLegacyRules(root,common or (if(root===decor)toolbar else 0))
            if(toolbar!=0 && roots.none { it===decor })scanLegacyRules(decor,toolbar)
            restoreKnownLegacyViews(clean)
            if(!gMasterOn || !gRefreshOff)restoreRefreshAccessories()
            index.nextPhase()
            scanIndependentPlayerControls()
            FeatureFaultGuard.run("series-episode-label") { SeriesEpisodeLabel.scan(gCurrentActivity) }
            }
            syncShortVideoMasks()
            syncCnHomeFragmentMasks()
            if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                enforceNativeMainBottomHidden(gCurrentActivity)
                enforceKnownFeedViewportBottomMargin()
            }
        } catch(e:Exception) { LogUtil.error("full-ui-scan failed",e) } finally { UiWorkBudget.record("full-ui-scan",scanStarted) }
    }

    private val uiScanScheduler by lazy {
        UiScanScheduler(mainHandler, { gMasterOn && (gControlOn || gPlayerOn ||
            gProgressOff || gRefreshOff || gRestoreControlsOnPause || PlayerTimelineOverlay.active() || MineUiCleaner.active() ||
            gAdOn || gDisableShoppingMall || PlayerControlCleaner.active() || SeriesEpisodeLabel.active()) }, ::scanVisibleUi, { scanMineUiIfNeeded() })
    }
    /** All dirty-layout hints converge on the same settled scan executor.
     * No second whole-window traversal with an independent cooldown. */
    private fun scanVisibleUi() { cleanupCoordinator.requestLayoutHint() }
    private fun scanIndependentPlayerControls() {
        if (!PlayerControlCleaner.active()) return
        if(!FeatureFaultGuard.available("player-control-scan")) { PlayerControlCleaner.restore();return }
        FeatureFaultGuard.run("player-control-scan") {
            PlayerControlCleaner.scan(gCurrentActivity, gMasterOn && !(gRestoreControlsOnPause && gVideoPaused),
                { NativeUiContract.isVideoSeekBar(it) }, { isKnownFullSeriesEntry(it) }, { isKnownBottomBackdrop(it) || isNativeVideoFeedBottomMask(it) },
                { v -> legacyViews.owns(v) || isKnownShoppingTabView(v) })
        }
    }
    fun startPeriodicScan() { uiScanScheduler.start(gCurrentActivity) }
    fun stopPeriodicScan() {
        uiScanScheduler.stop()
        cleanupCoordinator.cancel()
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MINE_UI_SCAN)
        mineScanPending=false
    }
    fun applyToCurrent() {
        mainHandler.post {
            scanAllWindows()
            uiScanScheduler.request()
        }
    }


    private fun refreshOneShortVideoHolder(
        holder: Any,
        configuration: android.content.res.Configuration,
    ) {
        try {
            holder.javaClass.getMethod(gNames.shortConfigMethod, android.content.res.Configuration::class.java)
                .invoke(holder, configuration)

            holder.javaClass.getMethod(gNames.shortLayoutResetMethod).invoke(holder)
        } catch (_: Throwable) {}
        shortVideoHolderRoot(holder)?.requestLayout()
    }

    fun refreshShortVideoWindowLayout(act: Activity) {
        val configuration = act.resources.configuration

        for (fragment in shortSeriesFragmentSnapshot().asReversed()) {
            if (activityFromFragment(fragment) !== act) continue
            for (fieldName in gNames.seriesLayoutFields) {
                val view = findFieldValue(fragment, fieldName) as? View ?: continue
                try { view.requestLayout() } catch (_: Throwable) {}
            }
            try {
                val pager = fragment.javaClass.getMethod(gNames.seriesPagerGetter).invoke(fragment) ?: continue
                val holder = pager.javaClass.getMethod(gNames.seriesHolderGetter).invoke(pager) ?: continue
                registerShortVideoHolder(holder)
                refreshOneShortVideoHolder(holder, configuration)
            } catch (_: Throwable) {}
        }

        for ((holder, _) in shortVideoHolderSnapshot().asReversed()) {
            if (!isShortVideoHolderVisible(holder)) continue
            refreshOneShortVideoHolder(holder, configuration)
        }
    }

    fun reapplySeriesPageState(
        owner: Any?,
        reason: String,
        refreshLayout: Boolean = true,
    ) {
        val act = owner as? Activity ?: activityFromFragment(owner) ?: return
        reapplyAfterWindowModeChange(act, reason, refreshLayout)
        mainHandler.postDelayed({
            if (act.isFinishing || act.isDestroyed || gCurrentActivity!==act) return@postDelayed
            if (refreshLayout && !UiWorkBudget.busy()) refreshShortVideoWindowLayout(act)
            if (gRestoreControlsOnPause) {
                refreshVideoPauseState("series-window:$reason")
            }
            scanAllWindows()
        }, 80L)
    }


    fun installNavigation(module:MainHook,classLoader:ClassLoader,pkg:String,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.constructors(clazz,hookId,block)
        if (pkg == TargetNames.CN_PACKAGE || pkg == TargetNames.OVERSEA_PACKAGE) {
            try {
                val mainClazz = Class.forName("com.dragon.read.pages.main.MainFragmentActivity", false, classLoader)
                val nativeMethods = when {
                    TargetNames.isUniversal(gNames) -> listOf("onCreate")
                    pkg == TargetNames.OVERSEA_PACKAGE -> {

                        listOf("onCreate", "B2", "N1", "f1", "j2")
                    }
                    gNames.profileId == "CN-7.3.3.18" -> {

                        listOf("onCreate", "X0", "z2", "M1", "h2")
                    }
                    gNames.profileId == "CN-7.3.2.32" -> {

                        listOf("onCreate", "d1", "y2", "L1", "g2")
                    }
                    else -> {

                        listOf("onCreate", "d1", "z2", "L1", "g2")
                    }
                }
                for ((index, methodName) in nativeMethods.withIndex()) {
                    ham(mainClazz, methodName, "nativeBottomFrame_${pkg.hashCode()}_$index") { chain ->
                        val act = chain.thisObject as? Activity
                        val result = chain.proceed()
                        if (act != null && gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                            mainHandler.post { enforceNativeMainBottomHidden(act) }
                        }
                        result
                    }
                }
                LogUtil.info("  ✓ native MainFragmentActivity BottomTabFrameLayout | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  native BottomTabFrameLayout Hook 未命中 | pkg=$pkg: $e")
            }

            try {
                val bottomFrameClazz = Class.forName("com.dragon.read.widget.BottomTabFrameLayout", false, classLoader)
                val verifiedBottomMethod = NativeHookContract.methods(bottomFrameClazz,
                    listOf(NativeHookContract.sig("setBottomTabBackground", "void", "int"))).singleOrNull()
                if (verifiedBottomMethod != null && bindingAudit.attempt("native-bottom-background", verifiedBottomMethod.toGenericString()) {
                    module.hook(verifiedBottomMethod).setId("nativeBottomBackground_${pkg.hashCode()}")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            val frame = chain.thisObject as? View
                            val result = chain.proceed()
                            FeatureFaultGuard.run("native-bottom-background") {
                                if (gMasterOn && gControlOn && !keepNativeNavigation() &&
                                    !(gRestoreControlsOnPause && gVideoPaused)) collapseNativeMainBottomFrame(frame)
                                if (isShoppingMallDisabled()) mainHandler.post {
                                    scanShoppingTabIfNeeded(gCurrentActivity, force = true)
                                }
                            }
                            result
                        })
                }) LogUtil.info("  ✓ verified BottomTabFrameLayout.setBottomTabBackground(int) | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  BottomTabFrameLayout 背景 Hook 未命中 | pkg=$pkg: $e")
            }

            if (!TargetNames.isUniversal(gNames)) try {
                val maskClassName: String
                val maskMethodName: String
                val maskIdName: String
                when {
                    pkg == TargetNames.OVERSEA_PACKAGE -> {
                        maskClassName = "vq3.a"
                        maskMethodName = "d"
                        maskIdName = "bottom_tab_mask"
                    }
                    gNames.profileId == "CN-7.3.3.18" -> {
                        maskClassName = "bu3.a"
                        maskMethodName = "e"
                        maskIdName = "ar9"
                    }
                    else -> {

                        maskClassName = "it3.a"
                        maskMethodName = "d"
                        maskIdName = "ar8"
                    }
                }
                val maskController = Class.forName(maskClassName, false, classLoader)
                val bind = maskController.getDeclaredMethod(maskMethodName, View::class.java)
                module.hook(bind).setId("videoFeedTabBottomMask_${pkg.hashCode()}")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val root = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                        val result = chain.proceed()
                        if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                            try {

                                val controllerMask = findFieldValue(chain.thisObject, "h") as? View
                                val byId = if (root != null) {
                                    val id = root.resources.getIdentifier(maskIdName, "id", gPkg)
                                    if (id != 0) root.findViewById<View>(id) else null
                                } else null
                                collapseNativeVideoFeedBottomMask(controllerMask ?: byId)
                                enforceNativeMainBottomHidden(gCurrentActivity)
                            } catch (_: Throwable) {}
                        }
                        result
                    })
                LogUtil.info("  ✓ VideoFeedTabBottomMask $maskClassName.$maskMethodName | id=$maskIdName")
            } catch (e: Throwable) {
                LogUtil.warn("  VideoFeedTabBottomMask Hook 未命中 | pkg=$pkg: $e")
            }

            try {
                val feedClazz = Class.forName(
                    "com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl",
                    false,
                    classLoader,
                )
                val layoutMethod = when {
                    pkg == TargetNames.OVERSEA_PACKAGE -> "Mf"
                    gNames.profileId == "CN-7.3.3.18" -> "Lg"

                    else -> "Eg"
                }
                val layoutHooks = if (TargetNames.isUniversal(gNames)) 0 else
                    ham(feedClazz, layoutMethod, "feedViewportBottomMargin_${pkg.hashCode()}") { chain ->
                    val root = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                    val exactOldFeed = pkg == TargetNames.CN_PACKAGE &&
                        (gNames.profileId == "CN-7.3.1.32" || gNames.profileId == "CN-7.3.2.32")
                    val oldMarker = gInsideFeedBottomMarginWrite.get() == true
                    if (exactOldFeed) gInsideFeedBottomMarginWrite.set(true)
                    val result = try { chain.proceed() } finally {
                        if (exactOldFeed) gInsideFeedBottomMarginWrite.set(oldMarker)
                    }
                    if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {

                        if (gNames.profileId == "CN-7.3.2.32" || gNames.profileId == "CN-7.3.1.32") {
                            for (delay in longArrayOf(0L, 32L, 120L)) {
                                mainHandler.postDelayed({
                                    if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                                        reclaimFeedViewportBottomMargin(root)
                                        enforceKnownFeedViewportBottomMargin()
                                    }
                                }, delay)
                            }
                        } else {
                            mainHandler.post { reclaimFeedViewportBottomMargin(root) }
                        }
                    }
                    result
                }

                val configHooks = ham(feedClazz, "onConfigurationChanged", "feedViewportConfig_${pkg.hashCode()}") { chain ->
                    val result = chain.proceed()
                    if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                        val root = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null }
                        for (delay in longArrayOf(0L, 24L, 90L, 180L)) {
                            mainHandler.postDelayed({
                                if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                                    reclaimFeedViewportBottomMargin(root)
                                    enforceKnownFeedViewportBottomMargin()
                                }
                            }, delay)
                        }
                    }
                    result
                }
                LogUtil.info("  Feed viewport hooks layout=$layoutHooks config=$configHooks | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  VideoFeedTabFragmentImpl bottomMargin Hook 未命中 | pkg=$pkg: $e")
            }

            if (pkg == TargetNames.CN_PACKAGE &&
                (gNames.profileId == "CN-7.3.1.32" || gNames.profileId == "CN-7.3.2.32")) {
                try {
                    val uiUtils = Class.forName("com.bytedance.common.utility.UIUtils", false, classLoader)
                    val updateMargin = uiUtils.getDeclaredMethod(
                        "updateLayoutMargin",
                        View::class.java,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    )
                    module.hook(updateMargin)
                        .setId("oldFeedBottomMarginWrite_${pkg.hashCode()}")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            var replacementArgs: Array<Any?>? = null
                            if (gInsideFeedBottomMarginWrite.get() == true &&
                                gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                                val view = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                                val bottom = try { chain.getArg(4) as? Int } catch (_: Throwable) { null }
                                if (view != null && bottom != null && bottom > 0) {
                                    replacementArgs = chain.args.toTypedArray().also { it[4] = 0 }
                                    synchronized(gKnownFeedViewportViews) { gKnownFeedViewportViews[view] = true }
                                    synchronized(gFeedViewportNativeBottomMargins) { gFeedViewportNativeBottomMargins[view] = bottom }
                                    LogUtil.info("旧版首页 bottomMargin 写入已拦截 | profile=${gNames.profileId} | id=${viewEntryName(view)} | ${bottom}px -> 0")
                                    LogUtil.incr("oldFeedBottomMarginWriteBlock")
                                }
                            }
                            if (replacementArgs != null) chain.proceed(replacementArgs) else chain.proceed()
                        })
                    LogUtil.info("  ✓ old CN UIUtils.updateLayoutMargin 精确拦截 | profile=${gNames.profileId}")
                } catch (e: Throwable) {
                    LogUtil.warn("  old CN updateLayoutMargin 精确拦截未命中: $e")
                }
            }
        }

        if (gNames.rightViewAgency.isNotBlank() && gNames.rightViewAgencyEventMethod.isNotBlank()) try {
            val agencyClass = Class.forName(gNames.rightViewAgency, false, classLoader)
            hac(agencyClass, "rightViewAgencyCtor") { chain ->
                val result = chain.proceed()
                registerRightViewAgency(chain.thisObject)
                result
            }

            ham(agencyClass, gNames.rightViewAgencyEventMethod, "rightViewAgencyEvent") { chain ->
                registerRightViewAgency(chain.thisObject)
                chain.proceed()
            }
            LogUtil.info("  ✓ 评论区 Agency ${gNames.rightViewAgency}.${gNames.rightViewAgencyEventMethod}")
        } catch (e: Throwable) {
            LogUtil.warn("  评论区 Agency Hook 失败: $e")
        }

    }
    fun installNativePlayerUi(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,scheduleDefaultSpeedApply:(String)->Unit) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.constructors(clazz,hookId,block)
        val shortVideoHolderClasses =
            listOf(gNames.holderBaseS1).filter { it.isNotBlank() }
        var shortPlaybackHookCount = 0
        shortVideoHolderClasses.forEachIndexed { classIndex, className ->
            try {
                val c = Class.forName(className, false, classLoader)
                ham(c, gNames.shortStateMethod, "shortState_${classIndex}") { chain ->
                    val result = chain.proceed()
                    try {
                        val holder = chain.thisObject
                        val state = chain.args.lastOrNull { it is Int } as? Int
                        registerShortVideoHolder(holder, state)
                        if (state == 1 || state == 2) {
                            mainHandler.post {
                                if (isShortVideoHolderVisible(holder)) {
                                    setVideoPaused(state == 2, "$className#${gNames.shortStateMethod}=$state")
                                    if (state == 1) scheduleDefaultSpeedApply("$className#${gNames.shortStateMethod}=1")
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        LogUtil.warn("short-video playback parse failed: $className: $e")
                    }
                    result
                }
                shortPlaybackHookCount++
            } catch (_: Throwable) {}
        }
        if (gNames.shortHolder.isNotBlank()) try {
            val c = Class.forName(gNames.shortHolder, false, classLoader)
            hac(c, "shortHolderCtor") { chain ->
                val result = chain.proceed()
                registerShortVideoHolder(chain.thisObject)
                result
            }
            ham(c, "onBind", "shortHolderBind") { chain ->
                val result = chain.proceed()

                registerShortVideoHolder(chain.thisObject, 0)
                if (gRestoreControlsOnPause) refreshVideoPauseState("short-holder-bind")
                result
            }

            try {
                val nativeClean = c.getDeclaredMethod(
                    gNames.shortControlsMethod,
                    Boolean::class.java,
                    Boolean::class.java,
                )
                module.hook(nativeClean)
                    .setId("shortNativeClean")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (!shouldForceShortVideoCleanMask()) return@Hooker chain.proceed()
                        try {
                            val requested = chain.getArg(0) as? Boolean
                            if (requested == false) {
                                val args = chain.args.toTypedArray()
                                args[0] = true
                                LogUtil.incr("shortNativeCleanForce")
                                return@Hooker chain.proceed(args)
                            }
                        } catch (_: Throwable) {}
                        chain.proceed()
                    })
                LogUtil.info("  ✓ native clean-screen ${gNames.shortHolder}.${gNames.shortControlsMethod}")
            } catch (e: Throwable) {
                LogUtil.warn("  native clean-screen hook missing: $e")
            }

            module.hook(c.getDeclaredMethod(gNames.shortMaskMethod, Boolean::class.java))
                .setId("shortMask")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val result = chain.proceed()
                    if (shouldForceShortVideoCleanMask()) rememberAndForceShortVideoMaskInvisible(chain.thisObject)
                    result
                })
        } catch (_: Throwable) {}

        if (gPkg == "com.phoenix.read" && gNames.homeFragmentMaskMethod.isNotBlank()) {
            try {
                val homeFragment = Class.forName(
                    "com.dragon.read.component.shortvideo.impl.v2.SeriesBookMallTabFragment",
                    false,
                    classLoader,
                )
                hac(homeFragment, "cnHomeFragmentCtor") { chain ->
                    val result = chain.proceed()
                    registerCnHomeFragment(chain.thisObject)
                    result
                }
                val homeMaskMethod = gNames.homeFragmentMaskMethod
                if (homeMaskMethod.isBlank()) throw NoSuchMethodException("homeFragmentMaskMethod blank")
                module.hook(homeFragment.getDeclaredMethod(homeMaskMethod, Boolean::class.java))
                    .setId("cnHomeMask")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        registerCnHomeFragment(chain.thisObject)

                        val args=FeatureFaultGuard.prepare("home-mask-native-args") {
                            if(shouldForceShortVideoCleanMask() && chain.getArg(0)==false) {
                                LogUtil.incr("homeNativeCleanForce")
                                chain.args.toTypedArray().apply { this[0]=true }
                            } else null
                        }
                        val result=NativeHookRegistrar.proceed(chain,args)
                        FeatureFaultGuard.run("home-mask-native-after") { forceCnHomeFragmentMaskInvisible(chain.thisObject) }
                        result
                    })
                LogUtil.info("  ✓ CN home fragment mask ${gNames.homeFragmentMaskMethod}/${gNames.homeFragmentMaskField}")
            } catch (e: Throwable) {
                LogUtil.warn("  CN home fragment mask missing: $e")
            }
        }

        LogUtil.info("  ✓ short-video playback detectors: $shortPlaybackHookCount")

        try {
            val c = Class.forName("com.ss.android.videoshop.mediaview.LayerHostMediaLayout", false, classLoader)
            ham(c, "execCommand", "videoCmd") { chain ->
                var command: Int? = null
                try {
                    val cmd = chain.getArg(0)
                    if (cmd != null) command = cmd.javaClass.getMethod("getCommand").invoke(cmd) as? Int
                } catch (_: Throwable) {}
                val result = chain.proceed()
                when (command) {
                    208 -> refreshVideoPauseState("command=208", true)
                    207, 214 -> refreshVideoPauseState("command=$command", false)
                }
                result
            }
            ham(c, "onVideoPause", "videoPauseDirect") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoPause", false)
                if(!TargetNames.isUniversal(gNames))setVideoPaused(true,"LayerHostMediaLayout#onVideoPause")
                result
            }
            ham(c, "onVideoPlay", "videoPlayDirect") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoPlay", true)
                SystemMediaBridge.onNativeVideoStart(
                    chain.thisObject, "LayerHostMediaLayout#onVideoPlay")
                if(!TargetNames.isUniversal(gNames)) {
                    setVideoPaused(false,"LayerHostMediaLayout#onVideoPlay")
                    scheduleDefaultSpeedApply("LayerHostMediaLayout#onVideoPlay")
                }
                result
            }
            ham(c, "onEnginePlayStart", "xhMediaLayerEngineStart") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onEnginePlayStart", true)
                SystemMediaBridge.onNativeVideoStart(chain.thisObject,
                    "LayerHostMediaLayout#onEnginePlayStart")
                result
            }
            ham(c, "onVideoReleased", "xhMediaLayerReleased") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoReleased", false)
                result
            }
            ham(c, "setCanPlayBackground", "xhNativeVideoBackgroundPermission") { chain ->
                try {
                    SystemMediaBridge.rememberOriginalBackgroundSetting(
                        chain.thisObject, chain.getArg(0) as? Boolean)
                } catch (_: Throwable) {}
                chain.proceed()
            }
            LogUtil.info("  ✓ video command detector + native background allowance observer")
        } catch (e: Throwable) { LogUtil.warn("  video command detector missing: $e") }

        fun hookToolbarLayer(className: String, hookId: String) {
            try {
                val c = Class.forName(className, false, classLoader)
                hac(c, hookId) { chain ->
                    val result = chain.proceed()
                    registerVideoToolbarLayer(chain.thisObject)
                    refreshVideoPauseState("layer-created:$className")
                    result
                }
                LogUtil.info("  ✓ toolbar layer tracker: $className")
            } catch (e: Throwable) { LogUtil.warn("  toolbar layer tracker missing: $className: $e") }
        }
        hookToolbarLayer("com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed", "fixedLayer")
        hookToolbarLayer("com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer", "customLayer")

        fun trackLayerFromCall(chain: XposedInterface.Chain) {
            try { registerVideoToolbarLayer(chain.thisObject) } catch (_: Throwable) {}
        }

        if (gNames.fixedToolbarShowMethod.isNotBlank()) try { val c = Class.forName("com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed", false, classLoader)
            ham(c, gNames.fixedToolbarShowMethod, "pb") { chain -> trackLayerFromCall(chain); if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else if(FeatureFaultGuard.test("legacy-toolbar-btmBlock") { chain.getArg(0)==true }) { LogUtil.incr("btmBlock");null } else chain.proceed() }
            LogUtil.info("  ✓ playerBtm") } catch (e: Exception) { LogUtil.warn("  ToolbarLayerFixed 未找到") }

        if (gNames.customizeToolbarShowMethod.isNotBlank()) try { val c = Class.forName("com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer", false, classLoader)
            ham(c, gNames.customizeToolbarShowMethod, "pt") { chain -> trackLayerFromCall(chain); if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else if(FeatureFaultGuard.test("legacy-toolbar-topBlock") { chain.getArg(0)==true }) { LogUtil.incr("topBlock");null } else chain.proceed() }
            LogUtil.info("  ✓ playerTop") } catch (e: Exception) { LogUtil.warn("  CustomizeToolbarLayer 未找到") }

        if (gNames.customizeToolbarApplyMethod.isNotBlank()) try { val c = Class.forName("com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer", false, classLoader)
            module.hook(c.getDeclaredMethod(gNames.customizeToolbarApplyMethod, Boolean::class.java, Boolean::class.java, Boolean::class.java)).setId("ctS").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> trackLayerFromCall(chain); if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else if(FeatureFaultGuard.test("legacy-toolbar-topBlock") { chain.getArg(0)==true }) { LogUtil.incr("topBlock");null } else chain.proceed() })
            LogUtil.info("  ✓ CustomizeToolbarLayer.${gNames.customizeToolbarApplyMethod}") } catch (e: Exception) { LogUtil.warn("  CustomizeToolbarLayer.${gNames.customizeToolbarApplyMethod} 未找到") }

        if (gNames.toolbarBase.isNotBlank()) try { val c = Class.forName(gNames.toolbarBase, false, classLoader)
            hac(c, "toolbarBaseCtor") { chain -> val r = chain.proceed(); registerToolbarBaseLayer(chain.thisObject); r }
            module.hook(c.getDeclaredMethod("a", Boolean::class.java)).setId("gt7c").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                registerToolbarBaseLayer(chain.thisObject)
                if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else if(FeatureFaultGuard.test("legacy-toolbar-toolbarBlock") { chain.getArg(0)==true }) { LogUtil.incr("toolbarBlock");null } else chain.proceed()
            })
            LogUtil.info("  ✓ ${gNames.toolbarBase}.a") } catch (e: Exception) { LogUtil.warn("  ${gNames.toolbarBase} 未找到") }

    }
    fun installViewHooks(module:MainHook,classLoader:ClassLoader,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.constructors(clazz,hookId,block)
        if (gNames.shortHolder.isNotBlank() &&
            gNames.shortLandscapeMethod.isNotBlank()) try {
            val c = Class.forName(gNames.shortHolder, false, classLoader);
            module.hook(c.getDeclaredMethod(gNames.shortLandscapeMethod, Boolean::class.java)).setId("fb").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else NativeHookRegistrar.proceed(chain,FeatureFaultGuard.prepare("legacy-landscape-args") {
                if(chain.getArg(0)==true)chain.args.toTypedArray().apply { this[0]=false } else null
            }) }); LogUtil.info("  ✓ ${gNames.shortHolder}.${gNames.shortLandscapeMethod}") } catch (e: Exception) { LogUtil.warn("  ${gNames.shortHolder} 未找到") }

        try {
            val c = Class.forName("android.view.LayoutInflater", false, classLoader)
            ham(c, "inflate", "inf") { chain ->
                val result = chain.proceed()
                if (result is ViewGroup && gMasterOn) {
                    if(activeLegacyMask()==0 && toolbarGuardMask()==0 && !gRestoreControlsOnPause)return@ham result
                    if(UiWorkBudget.fastInteractive()) {
                        UiWorkBudget.deferHotPath(2);requestDirtyRoot(result);return@ham result
                    }
                    LogUtil.incr("inflate")
                    if(UiWorkBudget.busy()) { requestDirtyRoot(result);return@ham result }
                    gNames.hideIdNames.forEach { resolveEntryId(it, result) }
                    gNames.progressIdNames.forEach { resolveEntryId(it, result, gProgressIdSet, "进度条资源") }
                    resolvePauseRestoreIds(result)
                    scanLegacyRules(result,activeLegacyMask() or toolbarGuardMask())
                }
                result
            }
            LogUtil.info("  ✓ inflate")
        } catch (e: Exception) { LogUtil.error("inflate", e) }

        try {
            val c = Class.forName("android.view.View", false, classLoader)
            ham(c, "setVisibility", "sv") { chain ->
                if (gInternalViewMutation.get() == true || ViewMutationRegistry.isMutating()) return@ham chain.proceed()
                val view = chain.thisObject as? View
                val targetVisibility = chain.getArg(0) as? Int
                val managedLegacy=view!=null && legacyViews.owns(view)
                if(view!=null && targetVisibility!=null) {
                    val replacement=ViewMutationRegistry.hostVisibility(view,targetVisibility)
                    if(replacement!=null && replacement!=targetVisibility) {
                        val args=chain.args.toTypedArray();args[0]=replacement
                        return@ham chain.proceed(args)
                    }
                }

                if (isShoppingMallDisabled() && view != null && targetVisibility != null &&
                    isKnownShoppingTabView(view)) {
                    val replacement=shoppingTabClaims.hostRequested(view,targetVisibility)
                    if(replacement!=null && replacement!=targetVisibility) {
                        val args=chain.args.toTypedArray()
                        args[0]=replacement
                        return@ham chain.proceed(args)
                    }
                }
                if (!gMasterOn || (gRestoreControlsOnPause && gVideoPaused)) return@ham chain.proceed()
                if(targetVisibility!=View.VISIBLE || view==null)return@ham chain.proceed()
                if(!(gControlOn || gPlayerOn || gProgressOff || gRefreshOff) &&
                    !PlayerControlCleaner.active() && !SeriesEpisodeLabel.active() &&
                    !PlayerTimelineOverlay.active() && !MineUiCleaner.active() && !gAdOn &&
                    !gDisableShoppingMall)return@ham chain.proceed()
                if(UiWorkBudget.fastInteractive()) {
                    // Existing registry/shopping ownership was honored above.
                    // Only preserve a previously managed hidden legacy view;
                    // never discover/classify or mutate new views mid-gesture.
                    if(targetVisibility==View.VISIBLE && view!=null) {
                        UiWorkBudget.deferHotPath(0)
                        requestDirtyRoot(view)
                        if(managedLegacy && view.visibility!=View.VISIBLE &&
                            (gControlOn || gPlayerOn || gProgressOff || gRefreshOff)) {
                            val args=chain.args.toTypedArray()
                            args[0]=view.visibility
                            return@ham chain.proceed(args)
                        }
                    }
                    return@ham chain.proceed()
                }
                val changedArgs=FeatureFaultGuard.prepare("legacy-view-visibility") {
                    LogUtil.incr("setVis")
                    if (targetVisibility == View.VISIBLE && view != null) {
                        val replacement = when {
                            shouldForceShortVideoCleanMask() && synchronized(gCleanMaskViews) { gCleanMaskViews.containsKey(view) } -> View.INVISIBLE
                            gRefreshOff && (synchronized(gKnownRefreshAccessoryViews) { gKnownRefreshAccessoryViews.containsKey(view) } || isRefreshAccessoryContainer(view)) -> {
                                synchronized(gKnownRefreshAccessoryViews) { gKnownRefreshAccessoryViews[view] = true }
                                View.GONE
                            }
                            gControlOn && isNativeMainBottomFrame(view) -> {
                                synchronized(gKnownMainBottomNavViews) { gKnownMainBottomNavViews[view] = true }
                                View.GONE
                            }
                            gControlOn && isNativeVideoFeedBottomMask(view) -> {
                                synchronized(gKnownBottomBackdropViews) { gKnownBottomBackdropViews[view] = true }
                                mainHandler.post { enforceNativeMainBottomHidden(gCurrentActivity) }
                                View.GONE
                            }
                            gControlOn && isHomeBottomBackdropMarker(view) -> {
                                mainHandler.post { collapseHomeBottomBackdrop(view) }
                                View.GONE
                            }
                            gControlOn && (quickMatch(view) || isKnownMainBottomNav(view) || isMainBottomNavContainer(view) || isKnownBottomBackdrop(view)) ->
                                if (shouldCollapseControl(view)) View.GONE else View.INVISIBLE
                            gPlayerOn && seriesToolbarKind(view) != 0 -> {
                                rememberSeriesToolbar(view, seriesToolbarKind(view))
                                View.INVISIBLE
                            }
                            gProgressOff && isProgressBar(view) -> View.GONE
                            else -> null
                        }
                        if (replacement != null) {
                            val effective=legacyViews.claim(view,replacement,View.VISIBLE) ?: return@prepare null
                            val args = chain.args.toTypedArray()
                            args[0] = effective
                            return@prepare args
                        }
                    }
                    null
                }
                NativeHookRegistrar.proceed(chain,changedArgs)
            }
            LogUtil.info("  ✓ setVis")
            // Return false (not consumed by the native click handler) for the
            // removed shopping-tab item and any of its icon/text descendants.
            ham(c, "performClick", "shoppingTabPerformClick") { chain ->
                if (isShoppingMallDisabled() &&
                    isWithinShoppingTab(chain.thisObject as? View)) {
                    false
                } else {
                    try { beforeNativeTabClick(chain.thisObject as? View) } catch (e: Throwable) {
                        LogUtil.warn("应用内小窗：点击触发失败 " + e.message)
                    }
                    chain.proceed()
                }
            }
            ham(c, "callOnClick", "shoppingTabCallOnClick") { chain ->
                if (isShoppingMallDisabled() &&
                    isWithinShoppingTab(chain.thisObject as? View)) {
                    false
                } else {
                    try { beforeNativeTabClick(chain.thisObject as? View) } catch (_: Throwable) {}
                    chain.proceed()
                }
            }
        } catch (e: Exception) { LogUtil.error("setVis", e) }
        try {
            val c = Class.forName("android.view.ViewGroup", false, classLoader)
            ham(c, "addView", "av") { chain ->
                val v = try { chain.getArg(0) as? View } catch (_: Throwable) { null }

                val result = chain.proceed()
                try {
                    if(v!=null) {
                        if(gMasterOn && UiWorkBudget.fastInteractive()) {
                            UiWorkBudget.deferHotPath(1);requestDirtyRoot(v);return@ham result
                        }
                        PlayerTimelineOverlay.onViewAdded(v)
                        if(UiWorkBudget.busy()) { requestDirtyRoot(v);return@ham result }
                        if(gMasterOn && gPlayerOn)installSeriesToolbarLayoutGuard(v)
                        requestMineWindowScan()
                    }
                    if (!gMasterOn || (gRestoreControlsOnPause && gVideoPaused)) return@ham result
                    LogUtil.incr("addView")
                    if (v != null) {
                        if (gControlOn && isNativeMainBottomFrame(v)) collapseNativeMainBottomFrame(v)
                        else if (gControlOn && isNativeVideoFeedBottomMask(v)) collapseNativeVideoFeedBottomMask(v)
                        else if (gControlOn && (quickMatch(v) || isMainBottomNavContainer(v))) blindView(v)
                        if (gRefreshOff && isRefreshAccessoryContainer(v)) hideRefreshAccessory(v)
                        if (gPlayerOn) hideSeriesToolbarView(v)
                        if (gProgressOff && isProgressBar(v) && v.visibility == View.VISIBLE) {

                            setModuleVisibility(v, View.GONE)
                        }
                    }
                } catch (_: Exception) {}
                result
            }
            LogUtil.info("  ✓ addView")
        } catch (e: Exception) { LogUtil.error("addView", e) }

        try {
            val holder = NativeHookContract.load(classLoader, NativeHookContract.HOLDER)
            val methods = NativeHookContract.methods(holder, NativeHookContract.recyclerBind)
            for ((index, method) in methods.withIndex()) {
                bindingAudit.attempt("native-recycler-bind", method.toGenericString()) {
                    module.hook(method).setId("xhRecyclerBind_$index")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
                                MineUiCleaner.hasOwnedRows()) {
                                val mineItem=runCatching {
                                    chain.thisObject?.javaClass?.getField("itemView")?.get(chain.thisObject) as? View
                                }.getOrNull()
                                MineUiCleaner.beforeBind(mineItem)
                            }
                            val result = chain.proceed()
                            if(gMasterOn && UiWorkBudget.fastInteractive()) {
                                UiWorkBudget.deferHotPath(3);requestFullScan();return@Hooker result
                            }
                            requestMineWindowScan()
                            if(UiWorkBudget.busy()) {
                                requestFullScan()
                                return@Hooker result
                            }
                            FeatureFaultGuard.run("native-recycler-bind") {
                                val activity = gCurrentActivity
                                if (gMasterOn && activity?.hasWindowFocus() == true) {
                                    val view = chain.thisObject?.javaClass?.getField("itemView")
                                        ?.get(chain.thisObject) as? View
                                    if (view != null && view.isAttachedToWindow &&
                                        isInsideCurrentActivityDecor(view)) {
                                        if (gControlOn && !(gRestoreControlsOnPause && gVideoPaused))
                                            scanTreeQuick(view)
                                        else scanTreeRestore(view)
                                        uiScanScheduler.request()
                                    }
                                }
                            }
                            result
                        })
                }
            }
            LogUtil.info("  ✓ verified recycler bind overloads=" + methods.size)
        } catch (e: Throwable) { LogUtil.warn("  Native recycler bind unavailable: " + e.javaClass.simpleName) }

    }

}
