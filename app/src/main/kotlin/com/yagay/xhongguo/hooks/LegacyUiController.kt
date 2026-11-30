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
    private val navigation=NativeNavigationController(settings,pkg,current)
    private val resources=LegacyResourceContract(names,pkg)
    fun resetResourceIds()=resources.resetResourceIds()
    fun seedResourceIds()=resources.seedResourceIds()
    fun invalidateShoppingScan()=navigation.invalidateShoppingScan()
    private val pauseState=PauseUiStateCore<Activity>()
    private val lastAppliedPause get()=pauseState.paused
    val gVideoPaused:Boolean get()=if(TargetNames.isUniversal(gNames))
        NativePlaybackSession.pausedFor(gCurrentActivity) ?: false else lastAppliedPause

    private val gRightViewAgencies=WeakNativeRegistry<Unit>()
    private val legacyViews=LegacyVisibilityOwners()
    private val bottom=LegacyBottomNavigationCleaner(names,pkg,current,::keepNativeNavigation,
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val masks=LegacyVideoMaskController(legacyViews)
    private val refreshCleaner=RefreshControlCleaner({gMasterOn && gRefreshOff},::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val seriesToolbar=SeriesToolbarController(names,current,{gMasterOn && gPlayerOn},
        {gMasterOn && gPlayerOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)

    private val pauseRestore=PauseControlRestoreLease()

    private val viewport=PlayerViewportController(mainHandler,{gCurrentActivity},{gPkg},
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused) && !keepNativeNavigation()})
    private val seriesLayoutTasks=EpochTaskGroup(mainHandler)

    private val nativeToolbar=LegacyNativeToolbarController(mainHandler,names,current,
        {gMasterOn && gRestoreControlsOnPause && gVideoPaused})
    private fun registerVideoToolbarLayer(layer:Any?)=nativeToolbar.register(layer)
    private fun registerToolbarBaseLayer(layer:Any?)=nativeToolbar.registerBase(layer)
    fun setVideoToolbarsVisible(visible:Boolean)=nativeToolbar.setVisible(visible)
    private val gShortVideoHolders=WeakNativeRegistry<Int>()
    private val gShortSeriesFragments=WeakNativeRegistry<Unit>()
    private val gCnHomeFragments=WeakNativeRegistry<Unit>()


    private fun quickMatch(v: View?): Boolean {
        if (v == null) return false
        if (keepNativeNavigation()) {
            val entry = viewEntryName(v)
            if (v.javaClass.name == "com.dragon.read.widget.BottomTabFrameLayout" ||
                entry == "bottom_bar_layout" || entry == "aot" ||
                entry == "bottom_tab_mask" || entry == "ar8" || entry == "ar9") return false
        }
        LogUtil.incr("matchCall")
        try { val id = v.id; if (id > 0 && resources.hideIds.contains(id)) { LogUtil.incr("matchHit"); return true } } catch (_: Exception) {}
        try { if (v.javaClass.name in resources.hideClasses) { LogUtil.incr("matchHit"); return true } } catch (_: Exception) {}
        if (isFullscreenWatchControl(v)) { LogUtil.incr("matchHit"); return true }
        if (bottom.isKnownFullSeriesEntry(v) || bottom.isHomeFullSeriesEntry(v)) { LogUtil.incr("matchHit"); return true }
        if (bottom.isKnownBottomBackdrop(v) || bottom.isHomeBottomBackdropMarker(v)) { LogUtil.incr("matchHit"); return true }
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

    private fun enforceKnownFeedViewportBottomMargin()=viewport.reconcile()
    private fun restoreFeedViewportBottomMargins(clear:Boolean=true)=viewport.restore(clear)

    val SHOP_ACTIVITY get()=navigation.SHOP_ACTIVITY
    val MAIN_TAB_ACTIVITY get()=navigation.MAIN_TAB_ACTIVITY
    fun isShoppingMallDisabled()=navigation.isShoppingMallDisabled()
    fun findMallBottomBarRoot(act:Activity)=navigation.findMallBottomBarRoot(act)
    fun restoreShoppingTabViews()=navigation.restoreShoppingTabViews()
    fun scanShoppingTabIfNeeded(act:Activity?,force:Boolean=false)=navigation.scanShoppingTabIfNeeded(act,force)
    fun isShoppingActivityIntent(intent:Intent?)=navigation.isShoppingActivityIntent(intent)
    fun observeNativeTabTouch(ev:android.view.MotionEvent?,act:Activity?)=navigation.observeNativeTabTouch(ev,act)
    fun nativeTabClickForLabel(act:Activity,label:String)=navigation.nativeTabClickForLabel(act,label)
    private fun isKnownShoppingTabView(view:View?)=navigation.isKnownShoppingTabView(view)
    private fun isWithinShoppingTab(view:View?)=navigation.isWithinShoppingTab(view)
    private fun beforeNativeTabClick(view:View?)=navigation.beforeNativeTabClick(view)

    private fun shouldCollapseControl(v: View?): Boolean {
        if (v == null) return false
        val idName = viewEntryName(v)

        if (idName == "iu1" || idName == "is7") return true
        if (bottom.isKnownFullSeriesEntry(v) || bottom.isHomeFullSeriesEntry(v)) return true
        if (bottom.isNativeMainBottomFrame(v) || bottom.isNativeVideoFeedBottomMask(v)) return true
        if (bottom.isKnownBottomBackdrop(v) || bottom.isHomeBottomBackdropMarker(v)) return true
        return bottom.isMainBottomNavContainer(v)
    }

    private fun setModuleVisibility(v:View,visibility:Int,role:LegacyVisibilityRole) {
        legacyViews.hide(v,role,visibility)
    }

    private fun blindView(v: View?) {
        if (v == null || !gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) return
        try {

            if(v.visibility!=View.VISIBLE && ViewMutationRegistry.desired(v)!=View.VISIBLE)return
            val before=v.visibility

            val collapse=shouldCollapseControl(v)
            val role=if(bottom.isKnownMainBottomNav(v) || bottom.isKnownBottomBackdrop(v) ||
                bottom.isNativeMainBottomFrame(v) || bottom.isNativeVideoFeedBottomMask(v))LegacyVisibilityRole.NAVIGATION else LegacyVisibilityRole.CONTROLS
            setModuleVisibility(v,if(collapse)View.GONE else View.INVISIBLE,role)
            if(before!=v.visibility) {
                if(collapse) {
                    ViewLayoutMutation.ensureLayout(v,true)
                    LogUtil.incr("collapseControl")
                }
                LogUtil.incr("blindOK")
            }
        } catch (_: Exception) {}
    }

    private fun restoreView(v:View?,role:LegacyVisibilityRole) { if(v!=null)legacyViews.restore(v,role) }

    fun restoreAllSavedViews() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { mainHandler.post { restoreAllSavedViews() };return }
        restoreFeedViewportBottomMargins(clear=true)
        val count=legacyViews.restoreAll()
                masks.clearEvidence()
        if(count>0)LogUtil.info("restore saved views: "+count)
    }
    private fun forceOnePauseRestoreView(v:View?) { pauseRestore.reveal(v) }

    private fun scanTreePauseRestore(v: View?) {
        if (v == null) return
        try {
            if (v.id > 0 && resources.pauseIds.contains(v.id)) {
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
                    seriesToolbar.remember(candidate, 2)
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
            for ((toolbar, _) in seriesToolbar.snapshot()) {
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
        val count=pauseRestore.restore()
        if(count>0)LogUtil.info("pause restore temporary states restored: $count")
    }

    private val uiRules by lazy {
        PlayerUiRuleEngine(bottom,masks,refreshCleaner,seriesToolbar,legacyViews,
            ::quickMatch,::blindView,::shouldCollapseControl,::isProgressBar,::requestFullScan)
    }
    private fun activeLegacyMask():Int {
        val s=settings()
        return UiRuleActivation.mask(s.master,gVideoPaused,s.restorePause,s.controls,s.player,s.progress,s.refresh)
    }
    private fun claimLegacyVisibility(view:View,mask:Int)=uiRules.claim(view,mask)
    private fun applyLegacyNode(node:View,active:Int)=uiRules.apply(node,active)
    private fun scanLegacyRules(root:View?,mask:Int,limit:Int=Int.MAX_VALUE)=uiRules.scan(root,mask,limit)
    private fun scanTreeQuick(v:View?) {
        if(gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused))
            scanLegacyRules(v,LegacyUiRules.QUICK)
    }
    private fun restoreAllControls() {
        restoreFeedViewportBottomMargins(clear = false)
        restoreShortVideoNativeControls()
        restoreKnownLegacyViews(false)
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
        return ContractResolver.legacyValue(fragment,"getActivity") as? Activity
    }

    private fun shortVideoHolderRoot(holder: Any): View? {
        return ContractResolver.legacyValue(holder,"getRootView") as? View
            ?: findFieldValue(holder,"itemView") as? View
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
            if(ContractResolver.legacyValue(holder,"isVideoPlaying")==true)return false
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
            masks.hide(mask,true)
            LogUtil.incr("shortMaskDirectFallback")
        } catch (e: Throwable) {
            LogUtil.warn("force short-video mask invisible failed: ${holder.javaClass.name}: $e")
        }
    }

    private fun restoreForcedShortVideoMask(holder: Any) {
        try {
            val mask = findFieldValue(holder, gNames.shortMaskField) as? View ?: return
            if(!masks.restoreHolder(mask))return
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

            masks.hide(mask,false)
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

    private data class PauseProbe(val owner:java.lang.ref.WeakReference<Activity>,val generation:Long,
        val reason:String,val fallback:Boolean?)
    private var pendingPauseProbe:PauseProbe?=null
    private val pauseProbeTask=Runnable {
        val probe=pendingPauseProbe ?: return@Runnable
        pendingPauseProbe=null
        val owner=probe.owner.get() ?: return@Runnable
        if(owner!==gCurrentActivity || probe.generation!=NativePlaybackSession.generation())return@Runnable
        val universal=TargetNames.isUniversal(gNames)
        val nativePaused=if(universal)NativePlaybackSession.pausedFor(owner) else null
        val shortState=if(!universal)detectPausedFromShortVideoHolders() else null
        val detected=if(universal)nativePaused else shortState ?: nativeToolbar.detectPaused() ?: probe.fallback
        if(detected!=null) {
            val source=if(nativePaused!=null)"verified-engine" else if(shortState!=null)"short-holder" else "layer"
            setVideoPaused(detected,probe.reason+"/"+source)
        } else LogUtil.warn("video state undetermined: "+probe.reason)
    }
    fun refreshVideoPauseState(reason:String,fallback:Boolean?=null) {
        val owner=gCurrentActivity ?: return
        val probe=PauseProbe(java.lang.ref.WeakReference(owner),NativePlaybackSession.generation(),reason,fallback)
        fun enqueue() {
            if(probe.owner.get()!==gCurrentActivity || probe.generation!=NativePlaybackSession.generation())return
            pendingPauseProbe=probe
            if(!mainHandler.hasCallbacks(pauseProbeTask))mainHandler.postDelayed(pauseProbeTask,60L)
        }
        if(Looper.myLooper()==mainHandler.looper)enqueue() else mainHandler.post { enqueue() }
    }
    private val pauseUiPending get()=pauseState.pending
    private val pauseRestoreTasks=EpochTaskGroup(mainHandler)
    private fun pauseTicketValid(ticket:PauseUiStateCore.Ticket<Activity>)=
        gMasterOn && gRestoreControlsOnPause && pauseState.valid(ticket,gCurrentActivity,NativePlaybackSession.generation()) &&
            ticket.paused==gVideoPaused
    private fun applyPauseTicket(ticket:PauseUiStateCore.Ticket<Activity>,reason:String) {
        if(!pauseTicketValid(ticket))return
        if(UiWorkBudget.busy()) { requestFullScan();return }
        try {
            if(ticket.paused) {
                restoreAllControls()
                if(!pauseTicketValid(ticket))return
                setVideoToolbarsVisible(true)
                if(!pauseTicketValid(ticket))return
                forcePauseRestoreControls()
            } else {
                restorePauseForcedViews()
                if(gPlayerOn && pauseTicketValid(ticket))setVideoToolbarsVisible(false)
            }
            if(!pauseTicketValid(ticket))return
            pauseState.applied(ticket)
            if(ticket.paused) {
                val delays=if(gNames.profileId=="CN-7.3.2.32")longArrayOf(120L,360L,720L) else longArrayOf(120L,360L)
                pauseRestoreTasks.cancel()
                for(delay in delays)pauseRestoreTasks.postDelayed({
                    if(pauseTicketValid(ticket)) {
                        restoreAllControls()
                        if(pauseTicketValid(ticket))setVideoToolbarsVisible(true)
                        if(pauseTicketValid(ticket))forcePauseRestoreControls()
                    }
                },delay)
            } else requestFullScan()
            LogUtil.info("pause control transaction applied paused="+ticket.paused+" reason="+reason)
        } catch(e:Exception) {
            requestFullScan();throw e
        } catch(e:LinkageError) {
            requestFullScan();throw e
        }
    }
    fun setVideoPaused(paused:Boolean,reason:String="callback",force:Boolean=false) {
        if(Looper.myLooper()!=mainHandler.looper) {
            val owner=java.lang.ref.WeakReference(gCurrentActivity)
            val epoch=NativePlaybackSession.generation()
            mainHandler.post {
                if(owner.get()===gCurrentActivity && epoch==NativePlaybackSession.generation())setVideoPaused(paused,reason,force)
            };return
        }
        val owner=gCurrentActivity
        val generation=NativePlaybackSession.generation()
        val previous=pauseState.current()
        val ticket=pauseState.update(owner,generation,paused,gMasterOn && gRestoreControlsOnPause,force)
        if(previous!=null && (ticket==null && !pauseState.valid(previous,owner,generation) ||
                ticket!=null && !previous.sameSession(ticket))) {
            pauseRestoreTasks.cancel()
            restorePauseForcedViews()
        }
        if(ticket==null)return
        pauseRestoreTasks.cancel()
        if(UiWorkBudget.busy())requestFullScan()
        else FeatureFaultGuard.run("ui-scan-pause-restore") { applyPauseTicket(ticket,reason) }
    }
    fun reconcilePauseRestore() {
        if(Looper.myLooper()!=mainHandler.looper) { mainHandler.post { reconcilePauseRestore() };return }
        if(!gMasterOn || !gRestoreControlsOnPause) {
            pauseRestoreTasks.cancel()
            pauseState.cancel()
            restorePauseForcedViews()
        } else setVideoPaused(gVideoPaused,"settings-reconcile",force=true)
    }
    private fun restoreKnownLegacyViews(clean:Boolean) {
        if(!clean || !gControlOn) {
            legacyViews.restore(LegacyVisibilityRole.CONTROLS)
            legacyViews.restore(LegacyVisibilityRole.MASK)
            masks.clearEvidence()
                    }
        if(!clean || !gControlOn || keepNativeNavigation())legacyViews.restore(LegacyVisibilityRole.NAVIGATION)
        if(!clean || !gPlayerOn)legacyViews.restore(LegacyVisibilityRole.TOOLBAR)
        if(!clean || !gProgressOff)legacyViews.restore(LegacyVisibilityRole.PROGRESS)
        if(!gMasterOn || !gRefreshOff)refreshCleaner.restore()
    }
    private fun scanTreeRestore(v:View?) {
        if(v==null)return
        for(node in legacyViews.snapshot(LegacyVisibilityRole.CONTROLS)) {
            var cursor:View?=node
            while(cursor!=null && cursor!==v)cursor=cursor.parent as? View
            if(cursor===v)restoreView(node,LegacyVisibilityRole.CONTROLS)
        }
    }

    private val progressPages=setOf("com.dragon.read.pages.main.MainFragmentActivity",
        "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
    private fun isProgressBar(v: View?): Boolean {
        if (v == null) return false
        try { val id = v.id; if (id > 0 && resources.progressIds.contains(id)) return true } catch (_: Exception) {}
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
    fun collectAllWindows():MutableList<View> = NativeWindowRoots.collect(gCurrentActivity)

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
            full={owner->performFullScan(owner)},
            dirty={owner,roots->scanDirtyRoots(owner,roots)}
        )
    }
    private fun requestDirtyRoot(view:View?) {
        if(!gMasterOn || view==null)return
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) { requestFullScan();return }
        if(activeLegacyMask()==0 && seriesToolbar.guardMask()==0 && !PlayerTimelineOverlay.active() && !PlayerControlCleaner.active()) {
            requestFullScan();return
        }
        cleanupCoordinator.requestDirty(view)
    }
    private fun scanDirtyRoots(owner:Activity,roots:List<View>):Boolean {
        if(!gMasterOn || gCurrentActivity!==owner)return false
        val started=android.os.SystemClock.uptimeMillis()
        var fallback=false
        val mask=activeLegacyMask() or seriesToolbar.guardMask()
        for(view in roots) {
            if(gCurrentActivity!==owner)return false
            if(!view.isAttachedToWindow || !isInsideCurrentActivityDecor(view)) { fallback=true;continue }
            resources.resolve(view)
            if(!scanLegacyRules(view,mask,128))fallback=true
            PlayerTimelineOverlay.onViewAdded(view)
        }
        if(gCurrentActivity!==owner)return false
        if(!fallback && !pauseUiPending && !(gRestoreControlsOnPause && gVideoPaused) &&
            PlayerControlCleaner.active() && FeatureFaultGuard.available("player-control-scan")) {
            val scoped=runCatching {
                PlayerControlCleaner.scanRight(owner,roots) { v->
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
    private val reconciliation=UiReconciliationCore<Activity>(
        current={gCurrentActivity},valid={ !it.isDestroyed && !it.isFinishing },
        isolate={ route,work->FeatureFaultGuard.run(route,work) })
    private fun performFullScan(owner:Activity) {
        if(gCurrentActivity!==owner)return
        val scanStarted=android.os.SystemClock.uptimeMillis()
        try {
            UiTraversalEngine.scoped { index->
                val decor=owner.window.decorView
                var roots:List<View> = listOf(decor)
                val port=UiReconciliationCore.Port<Activity>("timeline-ui-scan") { PlayerTimelineOverlay.onUiScan(it) }
                reconciliation.run(owner,listOf(
                    port,
                    UiReconciliationCore.Port("ui-scan-shopping") { scanShoppingTabIfNeeded(it) },
                    UiReconciliationCore.Port("ui-scan-roots") { a->
                        val observed=NativeWindowRoots.collect(a)
                        roots=(if(observed.isEmpty())listOf(decor) else observed).distinct()
                        scanMineUiIfNeeded(roots=roots)
                        index.nextPhase()
                        resources.resolve(decor)
                    },
                    UiReconciliationCore.Port("ui-scan-pause-restore") {
                        if(pauseUiPending) {
                            val ticket=pauseState.current()
                            if(ticket!=null && pauseTicketValid(ticket))applyPauseTicket(ticket,"settled-scan")
                            else {
                                pauseState.cancel()
                                pauseRestoreTasks.cancel()
                                restorePauseForcedViews()
                            }
                        }
                    },
                    UiReconciliationCore.Port("ui-scan-visibility") {
                        val mask=activeLegacyMask()
                        val common=mask and LegacyUiRules.TOOLBAR.inv()
                        val toolbar=(mask and LegacyUiRules.TOOLBAR) or seriesToolbar.guardMask()
                        for(root in roots) {
                            if(gCurrentActivity!==owner)return@Port
                            scanLegacyRules(root,common or (if(root===decor)toolbar else 0))
                        }
                        if(toolbar!=0 && roots.none { it===decor } && gCurrentActivity===owner)scanLegacyRules(decor,toolbar)
                    },
                    UiReconciliationCore.Port("ui-scan-release-claims") {
                        restoreKnownLegacyViews(gMasterOn && !(gRestoreControlsOnPause && gVideoPaused))
                        index.nextPhase()
                    },
                    UiReconciliationCore.Port("ui-scan-independent-controls") { scanIndependentPlayerControls() },
                    UiReconciliationCore.Port("series-episode-label") { SeriesEpisodeLabel.scan(it) }
                ))
            }
            reconciliation.run(owner,listOf(
                UiReconciliationCore.Port("ui-scan-series-masks") { syncShortVideoMasks() },
                UiReconciliationCore.Port("ui-scan-home-masks") { syncCnHomeFragmentMasks() },
                UiReconciliationCore.Port("ui-scan-bottom-navigation") { a->
                    if(gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused))
                        bottom.enforceNativeMainBottomHidden(a)
                },
                UiReconciliationCore.Port("ui-scan-viewport") { enforceKnownFeedViewportBottomMargin() }
            ))
        } catch(e:Exception) { LogUtil.error("full-ui-scan failed",e) }
        finally { UiWorkBudget.record("full-ui-scan",scanStarted) }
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
                { NativeUiContract.isVideoSeekBar(it) }, { bottom.isKnownFullSeriesEntry(it) }, { bottom.isKnownBottomBackdrop(it) || bottom.isNativeVideoFeedBottomMask(it) },
                { v -> legacyViews.owns(v) || isKnownShoppingTabView(v) })
        }
    }
    fun startPeriodicScan() { uiScanScheduler.start(gCurrentActivity) }
    fun stopPeriodicScan() {
        uiScanScheduler.stop()
        pendingPauseProbe=null
        mainHandler.removeCallbacks(pauseProbeTask)
        pauseRestoreTasks.cancel()
        pauseState.cancel()
        restorePauseForcedViews()
        viewport.cancel()
        seriesLayoutTasks.cancel()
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
        seriesLayoutTasks.cancel()
        val ref=java.lang.ref.WeakReference(act)
        seriesLayoutTasks.postDelayed({
            val ownerActivity=ref.get() ?: return@postDelayed
            if(ownerActivity.isFinishing || ownerActivity.isDestroyed || gCurrentActivity!==ownerActivity)return@postDelayed
            if(refreshLayout && !UiWorkBudget.busy())refreshShortVideoWindowLayout(ownerActivity)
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
                            mainHandler.post { bottom.enforceNativeMainBottomHidden(act) }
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
                    NativeHookRegistrar.install(module,verifiedBottomMethod,"nativeBottomBackground_${pkg.hashCode()}",Hooker { chain ->
                            val frame = chain.thisObject as? View
                            val result = chain.proceed()
                            FeatureFaultGuard.run("native-bottom-background") {
                                if (gMasterOn && gControlOn && !keepNativeNavigation() &&
                                    !(gRestoreControlsOnPause && gVideoPaused)) bottom.collapseNativeMainBottomFrame(frame)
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
                NativeHookRegistrar.install(module,bind,"videoFeedTabBottomMask_${pkg.hashCode()}",Hooker { chain ->
                        val root = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                        val result = chain.proceed()
                        if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                            try {

                                val controllerMask = findFieldValue(chain.thisObject, "h") as? View
                                val byId = if (root != null) {
                                    val id = root.resources.getIdentifier(maskIdName, "id", gPkg)
                                    if (id != 0) root.findViewById<View>(id) else null
                                } else null
                                bottom.collapseNativeVideoFeedBottomMask(controllerMask ?: byId)
                                bottom.enforceNativeMainBottomHidden(gCurrentActivity)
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
                    val result=viewport.nativeWrite(exactOldFeed) { chain.proceed() }
                    if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {

                        viewport.schedule(root,if(exactOldFeed)longArrayOf(0L,32L,120L) else longArrayOf(0L))
                    }
                    result
                }

                val configHooks = ham(feedClazz, "onConfigurationChanged", "feedViewportConfig_${pkg.hashCode()}") { chain ->
                    val result = chain.proceed()
                    if (gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)) {
                        val root = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null }
                        viewport.schedule(root,longArrayOf(0L,24L,90L,180L))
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
                    NativeHookRegistrar.install(module,updateMargin,"oldFeedBottomMarginWrite_${pkg.hashCode()}",Hooker { chain ->
                            var replacementArgs: Array<Any?>? = null
                            if(viewport.intercepting()) {
                                val view = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                                val bottom = try { chain.getArg(4) as? Int } catch (_: Throwable) { null }
                                if (view != null && bottom != null && bottom > 0) {
                                    replacementArgs = chain.args.toTypedArray().also { it[4] = 0 }
                                    viewport.rememberNativeWrite(view,bottom)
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
                NativeHookRegistrar.install(module,nativeClean,"shortNativeClean",Hooker { chain ->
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

            NativeHookRegistrar.install(module,c.getDeclaredMethod(gNames.shortMaskMethod, Boolean::class.java),"shortMask",Hooker { chain ->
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
                NativeHookRegistrar.install(module,homeFragment.getDeclaredMethod(homeMaskMethod, Boolean::class.java),"cnHomeMask",Hooker { chain ->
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
            NativeHookRegistrar.install(module,c.getDeclaredMethod(gNames.customizeToolbarApplyMethod, Boolean::class.java, Boolean::class.java, Boolean::class.java),"ctS",Hooker { chain -> trackLayerFromCall(chain); if (!gMasterOn || !gPlayerOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else if(FeatureFaultGuard.test("legacy-toolbar-topBlock") { chain.getArg(0)==true }) { LogUtil.incr("topBlock");null } else chain.proceed() })
            LogUtil.info("  ✓ CustomizeToolbarLayer.${gNames.customizeToolbarApplyMethod}") } catch (e: Exception) { LogUtil.warn("  CustomizeToolbarLayer.${gNames.customizeToolbarApplyMethod} 未找到") }

        if (gNames.toolbarBase.isNotBlank()) try { val c = Class.forName(gNames.toolbarBase, false, classLoader)
            hac(c, "toolbarBaseCtor") { chain -> val r = chain.proceed(); registerToolbarBaseLayer(chain.thisObject); r }
            NativeHookRegistrar.install(module,c.getDeclaredMethod("a", Boolean::class.java),"gt7c",Hooker { chain ->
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
            NativeHookRegistrar.install(module,c.getDeclaredMethod(gNames.shortLandscapeMethod, Boolean::class.java),"fb",Hooker { chain -> if (!gMasterOn || !gControlOn || (gRestoreControlsOnPause && gVideoPaused)) chain.proceed() else NativeHookRegistrar.proceed(chain,FeatureFaultGuard.prepare("legacy-landscape-args") {
                if(chain.getArg(0)==true)chain.args.toTypedArray().apply { this[0]=false } else null
            }) }); LogUtil.info("  ✓ ${gNames.shortHolder}.${gNames.shortLandscapeMethod}") } catch (e: Exception) { LogUtil.warn("  ${gNames.shortHolder} 未找到") }

        try {
            val c = Class.forName("android.view.LayoutInflater", false, classLoader)
            ham(c, "inflate", "inf") { chain ->
                val result = chain.proceed()
                if (result is ViewGroup && gMasterOn) {
                    if(activeLegacyMask()==0 && seriesToolbar.guardMask()==0 && !gRestoreControlsOnPause)return@ham result
                    if(UiWorkBudget.fastInteractive()) {
                        UiWorkBudget.deferHotPath(2);requestDirtyRoot(result);return@ham result
                    }
                    LogUtil.incr("inflate")
                    if(UiWorkBudget.busy()) { requestDirtyRoot(result);return@ham result }
                    resources.resolve(result)
                    scanLegacyRules(result,activeLegacyMask() or seriesToolbar.guardMask())
                }
                result
            }
            LogUtil.info("  ✓ inflate")
        } catch (e: Exception) { LogUtil.error("inflate", e) }

        try {
            val c = Class.forName("android.view.View", false, classLoader)
            ham(c, "setVisibility", "sv") { chain ->
                if (ViewMutationRegistry.isMutating()) return@ham chain.proceed()
                val view = chain.thisObject as? View
                val targetVisibility = chain.getArg(0) as? Int
                if(view!=null && targetVisibility!=null) {
                    val replacement=ViewMutationRegistry.hostVisibility(view,targetVisibility)
                    if(replacement!=null && replacement!=targetVisibility) {
                        val args=chain.args.toTypedArray();args[0]=replacement
                        return@ham chain.proceed(args)
                    }
                }

                if (!gMasterOn) return@ham chain.proceed()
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
                        if(legacyViews.owns(view) && view.visibility!=View.VISIBLE &&
                            (gControlOn || gPlayerOn || gProgressOff || gRefreshOff)) {
                            val args=chain.args.toTypedArray()
                            args[0]=view.visibility
                            return@ham chain.proceed(args)
                        }
                    }
                    return@ham chain.proceed()
                }
                val mask=activeLegacyMask()
                if(mask==0)return@ham chain.proceed()
                val changedArgs=FeatureFaultGuard.prepare("legacy-view-visibility") {
                    LogUtil.incr("setVis")
                    val effective=claimLegacyVisibility(view,mask) ?: return@prepare null
                    chain.args.toTypedArray().apply { this[0]=effective }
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
                        UiTraversalEngine.current()?.structureChanged(chain.thisObject as? View)
                        if(gMasterOn && UiWorkBudget.fastInteractive()) {
                            UiWorkBudget.deferHotPath(1);requestDirtyRoot(v);return@ham result
                        }
                        PlayerTimelineOverlay.onViewAdded(v)
                        if(UiWorkBudget.busy()) { requestDirtyRoot(v);return@ham result }
                        if(gMasterOn && gPlayerOn)seriesToolbar.installGuard(v)
                        requestMineWindowScan()
                    }
                    if (!gMasterOn || activeLegacyMask()==0) return@ham result
                    LogUtil.incr("addView")
                    if (v != null) {
                        applyLegacyNode(v,activeLegacyMask())
                    }
                } catch (_: Exception) {}
                result
            }
            // Structure can also change synchronously during a scan. Only
            // invalidate a scan-local index, never schedule work for removals.
            ham(c,"removeView","legacy-structure-remove") { chain->
                val result=chain.proceed()
                UiTraversalEngine.current()?.structureChanged(chain.thisObject as? View)
                result
            }
            ham(c,"removeAllViews","legacy-structure-remove-all") { chain->
                val result=chain.proceed()
                UiTraversalEngine.current()?.structureChanged(chain.thisObject as? View)
                result
            }
            LogUtil.info("  ✓ addView")
        } catch (e: Exception) { LogUtil.error("addView", e) }

        try {
            val holder = NativeHookContract.load(classLoader, NativeHookContract.HOLDER)
            val methods = NativeHookContract.methods(holder, NativeHookContract.recyclerBind)
            for ((index, method) in methods.withIndex()) {
                bindingAudit.attempt("native-recycler-bind", method.toGenericString()) {
                    NativeHookRegistrar.install(module,method,"xhRecyclerBind_$index",Hooker { chain ->
                            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
                                MineUiCleaner.hasOwnedRows()) {
                                val mineItem=runCatching {
                                    chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                                }.getOrNull()
                                MineUiCleaner.beforeBind(mineItem)
                            }
                            val result = chain.proceed()
                            val item=runCatching {
                                chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                            }.getOrNull()
                            if(gMasterOn && UiWorkBudget.fastInteractive()) {
                                UiWorkBudget.deferHotPath(3);requestDirtyRoot(item);return@Hooker result
                            }
                            requestMineWindowScan()
                            if(UiWorkBudget.busy()) {
                                requestDirtyRoot(item)
                                return@Hooker result
                            }
                            FeatureFaultGuard.run("native-recycler-bind") {
                                val activity = gCurrentActivity
                                if (gMasterOn && activity?.hasWindowFocus() == true) {
                                    val view = item
                                    if (view != null && view.isAttachedToWindow &&
                                        isInsideCurrentActivityDecor(view)) {
                                        if(activeLegacyMask()!=0) {
                                            if(!scanLegacyRules(view,activeLegacyMask(),128))requestDirtyRoot(view)
                                        } else scanTreeRestore(view)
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
