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
    private val gProgressOff get()=settings().progress
    private val gRestoreControlsOnPause get()=settings().restorePause
    private var gNextMineUiScanAt=0L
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

    private val legacyViews=LegacyVisibilityOwners()
    private val bottom=LegacyBottomNavigationCleaner(names,pkg,current,::keepNativeNavigation,
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val masks=LegacyVideoMaskController(legacyViews)
    private val refreshCleaner=RefreshControlCleaner({gMasterOn && gRefreshOff},::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val seriesToolbar=SeriesToolbarController(names,current,{gMasterOn && gPlayerOn},
        {gMasterOn && gPlayerOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)

    private val nativePauseControls=NativePauseControls(resources,seriesToolbar,::isInsideCurrentActivityDecor,
        {TargetNames.isUniversal(gNames)})

    private val viewport=PlayerViewportController(mainHandler,{gCurrentActivity},{gPkg},
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused) && !keepNativeNavigation()},
        {TargetNames.isUniversal(gNames)})
    private val seriesLayoutTasks=EpochTaskGroup(mainHandler)

    private val nativeToolbar=LegacyNativeToolbarController(mainHandler,names,current,
        {gMasterOn && gRestoreControlsOnPause && gVideoPaused})
    fun setVideoToolbarsVisible(visible:Boolean)=nativeToolbar.setVisible(visible)
    private val nativeControls=NativePageControls(names,current,{gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)},masks)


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

    private fun shouldCollapseControl(v: View?): Boolean {
        if (v == null) return false
        val idName = viewEntryName(v)

        if (idName == "iu1" || idName == "is7") return true
        if (bottom.isKnownFullSeriesEntry(v) || bottom.isHomeFullSeriesEntry(v)) return true
        if (bottom.isNativeMainBottomFrame(v) || bottom.isNativeVideoFeedBottomMask(v)) return true
        if (bottom.isKnownBottomBackdrop(v) || bottom.isHomeBottomBackdropMarker(v)) return true
        return bottom.isMainBottomNavContainer(v)
    }

    private fun restoreView(v:View?,role:LegacyVisibilityRole) { if(v!=null)legacyViews.restore(v,role) }

    fun restoreAllSavedViews() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { mainHandler.post { restoreAllSavedViews() };return }
        restoreFeedViewportBottomMargins(clear=true)
        val count=legacyViews.restoreAll()
                masks.clearEvidence()
        if(count>0)LogUtil.info("restore saved views: "+count)
    }
    private fun forcePauseRestoreControls(ticket:PauseUiStateCore.Ticket<Activity>) {
        val owner=gCurrentActivity ?: return
        if(!ticket.paused || !pauseTicketValid(ticket))return
        if(UiWorkBudget.busy()) { requestFullScan();return }
        nativePauseControls.reveal(owner,gPlayerOn,gControlOn) { pauseTicketValid(ticket) }
    }

    private fun restorePauseForcedViews()=nativePauseControls.restore()

    private val uiRules by lazy {
        PlayerUiRuleEngine(bottom,masks,refreshCleaner,seriesToolbar,legacyViews,
            ::quickMatch,::shouldCollapseControl,::isProgressBar,::requestFullScan)
    }
    private fun activeLegacyMask():Int {
        val s=settings()
        return UiRuleActivation.mask(s.master,gVideoPaused,s.restorePause,s.controls,s.player,s.progress,s.refresh)
    }
    private fun claimLegacyVisibility(view:View,mask:Int)=uiRules.claim(view,mask)
    private fun applyLegacyNode(node:View,active:Int)=uiRules.apply(node,active)
    private fun captureUiRevision():()->Boolean {
        val owner=gCurrentActivity
        val config=settings()
        val playback=NativePlaybackSession.generation()
        val pauseRevision=pauseState.current()
        return { gCurrentActivity===owner && settings()===config && NativePlaybackSession.generation()==playback &&
            pauseState.current()===pauseRevision }
    }
    private fun scanLegacyRules(root:View?,mask:Int,limit:Int=Int.MAX_VALUE,stillCurrent:()->Boolean=captureUiRevision())=
        uiRules.scan(root,mask,limit,stillCurrent)
    private fun restoreAllControls() {
        restoreFeedViewportBottomMargins(clear = false)
        restoreShortVideoNativeControls()
        restoreKnownLegacyViews(false)
    }

    fun registerShortSeriesFragment(fragment:Any?)=nativeControls.registerSeries(fragment)
    private fun activityFromFragment(fragment:Any?)=nativeControls.activityFromFragment(fragment)
    private fun detectPausedFromShortVideoHolders()=nativeControls.paused()
    private fun syncShortVideoMasks()=nativeControls.reconcileMasks()
    private fun syncCnHomeFragmentMasks()=nativeControls.reconcileHomeMasks()
    fun restoreShortVideoNativeControls()=nativeControls.restoreControls()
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
                forcePauseRestoreControls(ticket)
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
                        if(pauseTicketValid(ticket))forcePauseRestoreControls(ticket)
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
        val stillCurrent=captureUiRevision()
        val mask=activeLegacyMask() or seriesToolbar.guardMask()
        for(view in roots) {
            if(!stillCurrent())return gCurrentActivity===owner
            if(!view.isAttachedToWindow || !isInsideCurrentActivityDecor(view)) { fallback=true;continue }
            resources.resolve(view)
            if(!scanLegacyRules(view,mask,128,stillCurrent))fallback=true
            if(!stillCurrent())return gCurrentActivity===owner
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
                        val stillCurrent=captureUiRevision()
                        val mask=activeLegacyMask()
                        val common=mask and LegacyUiRules.TOOLBAR.inv()
                        val toolbar=(mask and LegacyUiRules.TOOLBAR) or seriesToolbar.guardMask()
                        for(root in roots) {
                            if(!scanLegacyRules(root,common or (if(root===decor)toolbar else 0),stillCurrent=stillCurrent)) {
                                if(gCurrentActivity===owner)requestFullScan()
                                return@Port
                            }
                        }
                        if(toolbar!=0 && roots.none { it===decor } && gCurrentActivity===owner &&
                            !scanLegacyRules(decor,toolbar,stillCurrent=stillCurrent))requestFullScan()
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


    fun refreshShortVideoWindowLayout(act:Activity)=nativeControls.refreshLayout(act)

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


    fun installNavigation(
        module: MainHook,
        classLoader: ClassLoader,
        pkg: String,
        bindingAudit: HookBindingAudit,
        registrar: NativeHookRegistrar,
    ) {
        NativePlayerNavigationHooks(
            mainHandler, names, this.pkg, current,
            { gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused) },
            ::keepNativeNavigation, navigation, bottom, viewport, nativePauseControls::registerRightViewAgency,
        ).install(module, classLoader, pkg, bindingAudit, registrar)
    }

    fun installNativePlayerUi(
        classLoader: ClassLoader,
        registrar: NativeHookRegistrar,
        scheduleDefaultSpeedApply: (String) -> Unit,
    ) {
        seriesToolbar.installNative(classLoader,registrar)
        NativePlayerUiHooks(mainHandler, names, pkg, settings, nativeControls, nativeToolbar,
            { gVideoPaused }, ::refreshVideoPauseState, { paused, reason -> setVideoPaused(paused, reason) })
            .install(classLoader, registrar, scheduleDefaultSpeedApply)
    }

    fun installViewHooks(
        module:MainHook,classLoader:ClassLoader,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar,
    ) {
        NativeViewHooks(
            names,{gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)},navigation,
            ::onViewInflated,::onVisibilityChanged,::onViewAdded,::onRecyclerBound,
        ).install(module,classLoader,bindingAudit,registrar)
    }

    private fun onViewInflated(result:Any?) {
        if (result is ViewGroup && gMasterOn) {
            if(Looper.myLooper()!=Looper.getMainLooper()) { requestDirtyRoot(result);return }
            if(activeLegacyMask()==0 && seriesToolbar.guardMask()==0 && !gRestoreControlsOnPause)return
            if(UiWorkBudget.fastInteractive()) {
                UiWorkBudget.deferHotPath(2);requestDirtyRoot(result);return
            }
            LogUtil.incr("inflate")
            if(UiWorkBudget.busy()) { requestDirtyRoot(result);return }
            resources.resolve(result)
            scanLegacyRules(result,activeLegacyMask() or seriesToolbar.guardMask())
        }
    }

    private fun onVisibilityChanged(chain:XposedInterface.Chain):Any? {
        if (ViewMutationRegistry.isMutating() || Looper.myLooper()!=Looper.getMainLooper()) return chain.proceed()
        val view = chain.thisObject as? View
        val targetVisibility = chain.getArg(0) as? Int
        if(view!=null && targetVisibility!=null) {
            val replacement=ViewMutationRegistry.hostVisibility(view,targetVisibility)
            if(replacement!=null && replacement!=targetVisibility) {
                val args=chain.args.toTypedArray();args[0]=replacement
                val result=chain.proceed(args)
                FeatureFaultGuard.run("ad-layer-visibility-evidence") {
                    NativeAdLayerViews.recordConstrainedVisibility(view,targetVisibility,replacement)
                }
                return result
            }
        }

        if (!gMasterOn) return chain.proceed()
        if(targetVisibility!=View.VISIBLE || view==null)return chain.proceed()
        if(!(gControlOn || gPlayerOn || gProgressOff || gRefreshOff) &&
            !PlayerControlCleaner.active() && !SeriesEpisodeLabel.active() &&
            !PlayerTimelineOverlay.active() && !MineUiCleaner.active() && !gAdOn &&
            !gDisableShoppingMall)return chain.proceed()
        if(UiWorkBudget.fastInteractive()) {
            // Existing registry/shopping ownership was honored above.
            // Only preserve a previously managed hidden legacy view;
            // never discover/classify or mutate new views mid-gesture.
            UiWorkBudget.deferHotPath(0)
            requestDirtyRoot(view)
            if(legacyViews.owns(view) && view.visibility!=View.VISIBLE &&
                (gControlOn || gPlayerOn || gProgressOff || gRefreshOff)) {
                val args=chain.args.toTypedArray()
                args[0]=view.visibility
                return chain.proceed(args)
            }
            return chain.proceed()
        }
        val mask=activeLegacyMask()
        if(mask==0)return chain.proceed()
        val changedArgs=FeatureFaultGuard.prepare("legacy-view-visibility") {
            LogUtil.incr("setVis")
            val effective=claimLegacyVisibility(view,mask) ?: return@prepare null
            chain.args.toTypedArray().apply { this[0]=effective }
        }
        return NativeHookRegistrar.proceed(chain,changedArgs)
    }

    private fun onViewAdded(parent:View?,v:View?) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { requestDirtyRoot(v);return }
        try {
            if(v!=null) {
                UiTraversalEngine.current()?.structureChanged(parent)
                if(gMasterOn && UiWorkBudget.fastInteractive()) {
                    UiWorkBudget.deferHotPath(1);requestDirtyRoot(v);return
                }
                PlayerTimelineOverlay.onViewAdded(v)
                if(UiWorkBudget.busy()) { requestDirtyRoot(v);return }
                if(gMasterOn && gPlayerOn)seriesToolbar.installGuard(v)
                requestMineWindowScan()
            }
            if (!gMasterOn || activeLegacyMask()==0) return
            LogUtil.incr("addView")
            if (v != null) {
                applyLegacyNode(v,activeLegacyMask())
            }
        } catch (_: Exception) {}
    }

    private fun onRecyclerBound(item:View?) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { requestDirtyRoot(item);return }
        if(gMasterOn && UiWorkBudget.fastInteractive()) {
            UiWorkBudget.deferHotPath(3);requestDirtyRoot(item);return
        }
        requestMineWindowScan()
        if(UiWorkBudget.busy()) {
            requestDirtyRoot(item)
            return
        }
        FeatureFaultGuard.run("native-recycler-bind") {
            val activity = gCurrentActivity
            if (gMasterOn && activity?.hasWindowFocus() == true) {
                val view = item
                if (view != null && view.isAttachedToWindow &&
                    isInsideCurrentActivityDecor(view)) {
                    val mask=activeLegacyMask()
                    if(mask!=0) {
                        if(!scanLegacyRules(view,mask,128))requestDirtyRoot(view)
                    } else scanTreeRestore(view)
                    if(gCurrentActivity===activity)uiScanScheduler.request()
                }
            }
        }
    }

}
