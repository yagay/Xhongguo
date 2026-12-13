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
    private val pkg:()->String,
    private val current:()->Activity?,
    private val nativeNavigation:()->Boolean,
    private val windowReapply:(Activity?,String,Boolean)->Unit
) {
    private val gPkg get()=pkg()
    private val gCurrentActivity get()=current()
    private val gMasterOn get()=settings().master
    private val gControlOn get()=settings().controls && !ControlRevealController.revealed()
    private val gDisableShoppingMall get()=settings().shoppingMall
    private val gPlayerOn get()=settings().player && !ControlRevealController.revealed()
    private val gAdOn get()=settings().ads
    private val gRefreshOff get()=settings().refresh
    private val gProgressOff get()=settings().progress && !ControlRevealController.revealed()
    private val gRestoreControlsOnPause get()=settings().restorePause
    private var gNextMineUiScanAt=0L
    private fun keepNativeNavigation()=nativeNavigation()
    private fun reapplyAfterWindowModeChange(a:Activity?,reason:String,refresh:Boolean)=windowReapply(a,reason,refresh)
    fun invalidateMineScan() { gNextMineUiScanAt=0L }
    private val navigation=NativeNavigationController(settings,pkg,current)
    fun invalidateShoppingScan()=navigation.invalidateShoppingScan()
    private val pauseState=PauseUiStateCore<Activity>()
    val gVideoPaused:Boolean get()=NativePlaybackSession.pausedFor(gCurrentActivity) ?: false

    private val legacyViews=LegacyVisibilityOwners()
    private val bottom=LegacyBottomNavigationCleaner(pkg,current,::keepNativeNavigation,
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val refreshCleaner=RefreshControlCleaner({gMasterOn && gRefreshOff},::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)
    private val seriesToolbar=SeriesToolbarController(current,{gMasterOn && gPlayerOn},
        {gMasterOn && gPlayerOn && !(gRestoreControlsOnPause && gVideoPaused)},
        ::isInsideCurrentActivityDecor,::collectUiTexts,legacyViews)

    private val nativePauseControls=NativePauseControls(seriesToolbar,::isInsideCurrentActivityDecor)

    private val viewport=PlayerViewportController(mainHandler,{gCurrentActivity},{gPkg},
        {gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused) && !keepNativeNavigation()})
    private val seriesLayoutTasks=EpochTaskGroup(mainHandler)

    private fun isInsideCurrentActivityDecor(v: View?): Boolean {
        if (v == null) return false
        val decor = try { gCurrentActivity?.window?.decorView } catch (_: Throwable) { null } ?: return false
        return UiTraversalEngine.contains(decor,v,80)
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
    fun beforeDiscoveredNativeTabSwitch(act:Activity,button:View)=navigation.beforeDiscoveredNativeTabSwitch(act,button)
    fun restoreShoppingTabViews()=navigation.restoreShoppingTabViews()
    fun scanShoppingTabIfNeeded(act:Activity?,force:Boolean=false)=navigation.scanShoppingTabIfNeeded(act,force)
    fun isShoppingActivityIntent(intent:Intent?)=navigation.isShoppingActivityIntent(intent)
    fun observeNativeTabTouch(ev:android.view.MotionEvent?,act:Activity?)=navigation.observeNativeTabTouch(ev,act)
    fun nativeTabClickForLabel(act:Activity,label:String)=navigation.nativeTabClickForLabel(act,label)
    private fun isKnownShoppingTabView(view:View?)=navigation.isKnownShoppingTabView(view)

    private fun restoreView(v:View?,role:LegacyVisibilityRole) { if(v!=null)legacyViews.restore(v,role) }

    fun restoreToolbarVisibility() {
        legacyViews.restore(LegacyVisibilityRole.TOOLBAR)
    }

    fun restoreAllSavedViews() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { mainHandler.post { restoreAllSavedViews() };return }
        restoreFeedViewportBottomMargins(clear=true)
        val count=legacyViews.restoreAll()
        if(count>0)LogUtil.info("restore saved views: "+count)
    }
    private fun forcePauseRestoreControls(ticket:PauseUiStateCore.Ticket<Activity>) {
        val owner=gCurrentActivity ?: return
        if(!ticket.paused || !pauseTicketValid(ticket))return
        if(UiWorkBudget.busy()) { requestFullScan();return }
        nativePauseControls.reveal(owner,gPlayerOn,gControlOn) { pauseTicketValid(ticket) }
    }

    private fun restorePauseForcedViews()=nativePauseControls.restore()

    private val controlRecognition=NativeControlRecognition(current,::keepNativeNavigation,
        bottom,::isInsideCurrentActivityDecor)
    private val uiRules:PlayerUiRuleEngine by lazy {
        PlayerUiRuleEngine(bottom,refreshCleaner,seriesToolbar,legacyViews,
            controlRecognition,{ if(steadyPlayback())cleanupCoordinator.requestLayoutHint() else requestFullScan() })
    }
    private fun activeLegacyMask():Int {
        if(MessagePageBoundary.protected(gCurrentActivity))return 0
        val s=settings()
        return UiRuleActivation.mask(s.master,gVideoPaused,s.restorePause,gControlOn,gPlayerOn,gProgressOff,s.refresh)
    }
    private fun captureHotViewRevision(view:View):()->Boolean {
        val owner=gCurrentActivity
        val revision=captureUiRevision()
        return { revision() && NativeWindowRoots.acceptsHotView(owner,view) }
    }
    private fun claimLegacyVisibility(view:View,mask:Int)=uiRules.claim(view,mask,captureHotViewRevision(view))
    private fun applyLegacyNode(node:View,active:Int)=uiRules.apply(node,active,captureHotViewRevision(node))
    private fun captureUiRevision():()->Boolean {
        val owner=gCurrentActivity
        val config=settings()
        val playback=NativePlaybackSession.generation()
        val pauseRevision=pauseState.current()
        val revealRevision=ControlRevealController.revision()
        return { gCurrentActivity===owner && settings()===config && NativePlaybackSession.generation()==playback &&
            pauseState.current()===pauseRevision && ControlRevealController.revision()==revealRevision }
    }
    private fun scanLegacyRules(root:View?,mask:Int,limit:Int=Int.MAX_VALUE,stillCurrent:()->Boolean=captureUiRevision())=
        uiRules.scan(root,mask,limit,stillCurrent)
    private fun restoreAllControls() {
        restoreFeedViewportBottomMargins(clear = false)
        restoreKnownLegacyViews(false)
        PlayerControlCleaner.restore("pause-or-temporary-reveal")
    }

    private fun activityFromFragment(fragment:Any?)=
        fragment?.let { NativeMetadataAccess.call(it,"getActivity") as? Activity }
    private data class PauseProbe(val owner:java.lang.ref.WeakReference<Activity>,val generation:Long,
        val reason:String)
    private var pendingPauseProbe:PauseProbe?=null
    private val pauseProbeTask=Runnable {
        val probe=pendingPauseProbe ?: return@Runnable
        pendingPauseProbe=null
        val owner=probe.owner.get() ?: return@Runnable
        if(owner!==gCurrentActivity || probe.generation!=NativePlaybackSession.generation())return@Runnable
        val paused=NativePlaybackSession.pausedFor(owner)
        if(paused!=null)setVideoPaused(paused,probe.reason+"/verified-engine")
        else LogUtil.warn("video state undetermined: "+probe.reason)
    }
    fun refreshVideoPauseState(reason:String,fallback:Boolean?=null) {
        val owner=gCurrentActivity ?: return
        val probe=PauseProbe(java.lang.ref.WeakReference(owner),NativePlaybackSession.generation(),reason)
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
                forcePauseRestoreControls(ticket)
            } else {
                restorePauseForcedViews()
            }
            if(!pauseTicketValid(ticket))return
            pauseState.applied(ticket)
            if(ticket.paused) {
                val delays=longArrayOf(120L,360L)
                pauseRestoreTasks.cancel()
                for(delay in delays)pauseRestoreTasks.postDelayed({
                    if(pauseTicketValid(ticket)) {
                        restoreAllControls()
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
        NativeHomeHeaderCleaner.refresh()
        NativeBottomTabCleaner.refresh()
        NativeComposeCatalog.refresh()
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

    fun collectAllWindows():MutableList<View> = NativeWindowRoots.collect(gCurrentActivity)

    private var mineScanOwner=java.lang.ref.WeakReference<Activity>(null)
    private var mineScanRevision=0L
    fun requestMineWindowScan() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
        val owner=gCurrentActivity ?: return
        if (!MineUiCleaner.active() || !MineUiCleaner.isMain(owner)) return
        val route=RuntimeWorkScheduler.Route.MINE_UI_SCAN
        if(mineScanOwner.get()===owner && RuntimeWorkScheduler.pending(route))return
        val expected=java.lang.ref.WeakReference(owner)
        val revision=++mineScanRevision
        mineScanOwner=expected
        RuntimeWorkScheduler.submit(route,180L,Runnable {
            if(revision!=mineScanRevision)return@Runnable
            val currentOwner=expected.get()
            mineScanOwner.clear()
            if(currentOwner==null)return@Runnable
            if(gCurrentActivity!==currentOwner || currentOwner.isDestroyed || currentOwner.isFinishing)return@Runnable
            if(UiWorkBudget.busy()) { requestMineWindowScan();return@Runnable }
            scanMineUiIfNeeded()
        })
    }
    private fun scanMineUiIfNeeded(force: Boolean = false,roots:List<View>?=null) {
        val owner=gCurrentActivity ?: return
        if (!MineUiCleaner.active() || !MineUiCleaner.isMain(owner) || owner.isFinishing || owner.isDestroyed) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now < gNextMineUiScanAt) return
        gNextMineUiScanAt = now + 750L
        val scanRoots=roots ?: NativeWindowRoots.collect(owner)
        if(gCurrentActivity!==owner)return
        UiTraversalEngine.scoped { if(gCurrentActivity===owner)MineUiCleaner.scan(owner,scanRoots) }
    }

    // Use the already committed native playback state; no SDK poll or
    // hierarchy search in the global layout callback.
    private fun playbackEventDriven(owner:Activity):Boolean =
        (NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.SERIES ||
            NativeBusinessResolver.isLandscapePage(owner.javaClass) ||
            NativeBusinessResolver.isAlbumDetail(owner.javaClass)) &&
            NativePlaybackSession.pausedFor(owner)==false
    private fun steadyPlayback():Boolean=gCurrentActivity?.let(::playbackEventDriven)==true
    private val cleanupCoordinator:UiCleanupCoordinator by lazy {
        UiCleanupCoordinator(
            current={gCurrentActivity},
            full={owner->performFullScan(owner)},
            dirty={owner,roots->scanDirtyRoots(owner,roots)},
            eventDriven=::playbackEventDriven,
            resetFull={fullScan=null}
        )
    }
    private val firstDraw by lazy {
        FirstDrawCleanup(current,{gMasterOn && (activeLegacyMask()!=0 || seriesToolbar.guardMask()!=0 ||
            PlayerControlCleaner.active() || MineUiCleaner.active() || isShoppingMallDisabled())},
            ::discoverFirstDrawRegions,::performFirstDraw,::deferFirstDraw)
    }
    private fun firstDrawCandidate(view:View):Boolean {
        if(!gMasterOn || ViewMutationRegistry.isMutating())return false
        if(PlayerControlCleaner.firstDrawCandidate(view))return true
        if(activeLegacyMask()!=0 && NativeUiContract.isVideoSeekBar(view))return true
        if(MineUiCleaner.active() && MineUiCleaner.isBoundSurface(view))return true
        if(isShoppingMallDisabled() && NativeMetadataAccess.extendsType(view.javaClass,"com.dragon.read.widget.BottomTabFrameLayout"))return true
        return false
    }
    /** A bounded initial inventory only schedules known anchors. Complex
     * page recognition remains in UiCleanupCoordinator. */
    private fun discoverFirstDrawRegions(owner:Activity,root:View):List<View> {
        if(gCurrentActivity!==owner || MessagePageBoundary.protected(owner))return emptyList()
        val anchors=linkedSetOf<View>()
        val queue=java.util.ArrayDeque<View>()
        queue.add(root)
        var visited=0
        while(queue.isNotEmpty() && visited++<FirstDrawPolicy.MAX_PAGE_NODES && anchors.size<24) {
            val node=queue.removeFirst()
            if(!node.isAttachedToWindow || node.rootView!==root || node.visibility!=View.VISIBLE)continue
            if(PlayerControlCleaner.firstDrawAnchor(node) ||
                (activeLegacyMask()!=0 && NativeUiContract.isVideoSeekBar(node)) ||
                (MineUiCleaner.active() && MineUiCleaner.isNativeAdTarget(node))) {
                anchors.add(PlayerControlCleaner.firstDrawRegion(node))
            }
            for(child in UiTraversalEngine.childList(node)) {
                if(visited+queue.size>=FirstDrawPolicy.MAX_PAGE_NODES)break
                queue.addLast(child)
            }
        }
        return anchors.toList()
    }
    private fun requestFirstDraw(view:View?,force:Boolean=false) {
        if(view==null || !gMasterOn || ViewMutationRegistry.isMutating() || MessagePageBoundary.protected(gCurrentActivity))return
        if(force || firstDrawCandidate(view)) {
            firstDraw.request(PlayerControlCleaner.firstDrawRegion(view))
        }
    }
    private fun deferFirstDraw(owner:Activity,roots:List<View>,full:Boolean) {
        if(gCurrentActivity!==owner || !gMasterOn)return
        if(full)requestFullScan()
        else for(view in roots)requestDirtyRoot(view)
    }
    private fun performFirstDraw(owner:Activity,root:View,region:View,budget:()->Boolean):Boolean {
        if(gCurrentActivity!==owner || !gMasterOn)return false
        val revision=captureUiRevision()
        val valid={revision() && budget()}
        val decor=owner.window.peekDecorView() ?: return false
        return UiTraversalEngine.scoped {
            var complete=true
            // Prioritize configured native controls before legacy traversal;
            // a partial legacy scan may not suppress the independent port.
            val allowed=!(gRestoreControlsOnPause && gVideoPaused) && !pauseUiPending
            if(root===decor && allowed && PlayerControlCleaner.active() && valid()) {
                val right=PlayerControlCleaner.rightRegion(region)
                if(right!=null) {
                    if(!PlayerControlCleaner.scanRight(owner,listOf(right),valid,early=true) {
                        legacyViews.owns(it) || isKnownShoppingTabView(it)
                    })complete=false
                } else if(PlayerControlCleaner.firstDrawAnchor(region)) {
                    PlayerControlCleaner.scan(owner,true,{ NativeUiContract.isVideoSeekBar(it) },
                        { bottom.isKnownFullSeriesEntry(it) },
                        { bottom.isKnownBottomBackdrop(it) || bottom.isNativeVideoFeedBottomMask(it) },
                        { legacyViews.owns(it) || isKnownShoppingTabView(it) },valid,early=true,earlyRoots=listOf(region))
                    if(!valid())complete=false
                }
            }
            if(valid() && MineUiCleaner.active() && MineUiCleaner.isMain(owner) && MineUiCleaner.isBoundSurface(region)) {
                if(!MineUiCleaner.firstDraw(owner,region,valid))complete=false
            }
            val mask=activeLegacyMask() or seriesToolbar.guardMask()
            if(valid() && mask!=0 && !scanLegacyRules(region,mask,FirstDrawPolicy.MAX_EARLY_LEGACY_NODES,valid))complete=false
            if(isShoppingMallDisabled() && NativeMetadataAccess.extendsType(region.javaClass,"com.dragon.read.widget.BottomTabFrameLayout"))complete=false
            complete && valid()
        }
    }
    private fun requestDirtyRoot(view:View?) {
        if(!gMasterOn || view==null)return
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) {
            val ref=java.lang.ref.WeakReference(view)
            mainHandler.post { ref.get()?.let(::requestDirtyRoot) }
            return
        }
        if(!NativeWindowRoots.acceptsHotView(gCurrentActivity,view)) { if(!steadyPlayback())requestFullScan();return }
        if(activeLegacyMask()==0 && seriesToolbar.guardMask()==0 && !PlayerTimelineOverlay.active() && !PlayerControlCleaner.active()) {
            if(!steadyPlayback())requestFullScan();return
        }
        cleanupCoordinator.requestDirty(view)
    }
    private fun scanDirtyRoots(owner:Activity,roots:List<View>):Boolean =
        UiTraversalEngine.scoped { index->scanDirtyRootsIndexed(owner,roots,index) }
    private fun scanDirtyRootsIndexed(owner:Activity,roots:List<View>,index:UiTraversalEngine):Boolean {
        if(!gMasterOn || gCurrentActivity!==owner || MessagePageBoundary.protected(owner))return false
        val started=android.os.SystemClock.uptimeMillis()
        var fallback=false
        val stillCurrent=captureUiRevision()
        val mask=activeLegacyMask() or seriesToolbar.guardMask()
        for(view in roots) {
            if(!stillCurrent())return gCurrentActivity===owner
            if(!view.isAttachedToWindow)continue
            if(!isInsideCurrentActivityDecor(view)) { fallback=true;continue }
            if(!scanLegacyRules(view,mask,128,stillCurrent))fallback=true
            if(!stillCurrent())return gCurrentActivity===owner
            PlayerTimelineOverlay.onViewAdded(view)
        }
        if(!stillCurrent())return gCurrentActivity===owner
        index.nextPhase()
        if(!fallback && !pauseUiPending && !(gRestoreControlsOnPause && gVideoPaused) &&
            (!playbackEventDriven(owner) || roots.all { PlayerControlCleaner.rightRegion(it)!=null }) &&
            PlayerControlCleaner.active() && FeatureFaultGuard.available("player-control-scan")) {
            val scoped=runCatching {
                PlayerControlCleaner.scanRight(owner,roots,stillCurrent) { v->
                    legacyViews.owns(v) || isKnownShoppingTabView(v)
                }
            }.onFailure { LogUtil.warn("右侧增量清理失败 "+it.javaClass.simpleName) }.getOrDefault(false)
            if(scoped) {
                UiWorkBudget.record("dirty-right-controls",started)
                return false
            }
        }
        if(playbackEventDriven(owner)) {
            // Non-right native controls already have a bounded region scanner.
            // Never promote an ordinary progress/label update to a page scan.
            val regions=roots.filter { it.isAttachedToWindow && PlayerControlCleaner.firstDrawCandidate(it) }
                .map(PlayerControlCleaner::firstDrawRegion).distinct()
            if(!pauseUiPending && PlayerControlCleaner.active() && regions.isNotEmpty()) {
                for(region in regions) {
                    if(!stillCurrent())return true
                    if(android.os.SystemClock.uptimeMillis()-started>=4L) { fallback=true;break }
                    PlayerControlCleaner.scan(owner,true,{ NativeUiContract.isVideoSeekBar(it) },
                        { bottom.isKnownFullSeriesEntry(it) },
                        { bottom.isKnownBottomBackdrop(it) || bottom.isNativeVideoFeedBottomMask(it) },
                        { v->legacyViews.owns(v) || isKnownShoppingTabView(v) },stillCurrent,
                        early=true,earlyRoots=listOf(region))
                }
            }
            UiWorkBudget.record("dirty-playback-regions",started)
            return fallback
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
    private class FullScan(val owner:Activity,val valid:()->Boolean,
        val ports:List<UiReconciliationCore.Port<Activity>>,var next:Int=0,
        var controlSteps:Iterator<Unit>?=null,var controlSlices:Int=0,var controlCpu:Long=0L,var controlMax:Long=0L)
    private var fullScan:FullScan?=null
    private fun buildFullScan(owner:Activity):FullScan {
        val passCurrent=captureUiRevision()
        val decor=owner.window.decorView
        var roots:List<View> = listOf(decor)
        val port=UiReconciliationCore.Port<Activity>("timeline-ui-scan") { PlayerTimelineOverlay.onUiScan(it) }
        return FullScan(owner,passCurrent,listOf(
                    port,
                    UiReconciliationCore.Port("ui-scan-shopping") { scanShoppingTabIfNeeded(it) },
                    UiReconciliationCore.Port("ui-scan-roots") { a->
                        val observed=NativeWindowRoots.collect(a)
                        roots=(if(observed.isEmpty())listOf(decor) else observed).distinct()
                        scanMineUiIfNeeded(roots=roots)
                        UiTraversalEngine.current()?.nextPhase()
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
                        val stillCurrent=passCurrent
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
                        UiTraversalEngine.current()?.nextPhase()
                    },
                    UiReconciliationCore.Port("ui-scan-independent-controls") { scanIndependentPlayerControls(it,passCurrent) },
                    UiReconciliationCore.Port("series-episode-label") { SeriesEpisodeLabel.scan(it) },
                    UiReconciliationCore.Port("ui-scan-bottom-navigation") { a->
                        if(gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused))
                            bottom.enforceNativeMainBottomHidden(a)
                    },
                    UiReconciliationCore.Port("ui-scan-viewport") { enforceKnownFeedViewportBottomMargin() }
                ))
    }
    private fun performFullScan(owner:Activity):Boolean {
        if(gCurrentActivity!==owner || MessagePageBoundary.protected(owner)) { fullScan=null;return true }
        var scan=fullScan
        if(scan==null || scan.owner!==owner) {
            scan=buildFullScan(owner);fullScan=scan
        }
        val work=scan
        if(!work.valid()) {
            fullScan=null;requestFullScan();return true
        }
        val started=android.os.SystemClock.uptimeMillis()
        try {
            if(playbackEventDriven(owner) || NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.SERIES ||
                NativeBusinessResolver.isLandscapePage(owner.javaClass) || NativeBusinessResolver.isAlbumDetail(owner.javaClass)) {
                val port=work.ports[work.next]
                if(port.id=="ui-scan-independent-controls") {
                    val steps=work.controlSteps ?: independentControlSteps(owner,work.valid).iterator().also { work.controlSteps=it }
                    var finished=true
                    FeatureFaultGuard.run("player-control-scan") {
                        finished=UiTraversalEngine.scoped { ControlScanSlice.advance(steps,android.os.SystemClock::uptimeMillis) }
                    }
                    val elapsed=android.os.SystemClock.uptimeMillis()-started
                    work.controlSlices++;work.controlCpu+=elapsed;work.controlMax=maxOf(work.controlMax,elapsed)
                    UiWorkBudget.record("control-role-slice",started)
                    if(finished) {
                        LogUtil.info("播放器控件分批: slices="+work.controlSlices+" cpuMs="+work.controlCpu+" maxSliceMs="+work.controlMax)
                        work.controlSteps=null;work.next++
                    }
                } else {
                    work.next++
                    UiTraversalEngine.scoped { reconciliation.run(owner,listOf(port),work.valid) }
                    UiWorkBudget.record(port.id,started)
                }
            } else {
                UiTraversalEngine.scoped { reconciliation.run(owner,work.ports.drop(work.next),work.valid) }
                work.next=work.ports.size
                UiWorkBudget.record("full-ui-scan",started)
            }
        } catch(e:Exception) { fullScan=null;throw e }
        catch(e:LinkageError) { fullScan=null;throw e }
        if(!work.valid()) {
            fullScan=null
            if(gCurrentActivity===owner)requestFullScan()
            return true
        }
        if(work.next<work.ports.size)return false
        fullScan=null
        return true
    }

    private val uiScanScheduler by lazy {
        UiScanScheduler(mainHandler, { gMasterOn && (gControlOn || gPlayerOn ||
            gProgressOff || gRefreshOff || gRestoreControlsOnPause || PlayerTimelineOverlay.active() || MineUiCleaner.active() ||
            gAdOn || gDisableShoppingMall || PlayerControlCleaner.active() || SeriesEpisodeLabel.active()) }, ::scanVisibleUi, { scanMineUiIfNeeded() })
    }
    /** All dirty-layout hints converge on the same settled scan executor.
     * No second whole-window traversal with an independent cooldown. */
    private fun scanVisibleUi() { cleanupCoordinator.requestLayoutHint() }
    private fun independentControlSteps(owner:Activity,stillCurrent:()->Boolean):Sequence<Unit> {
        if(!stillCurrent() || gCurrentActivity!==owner || !PlayerControlCleaner.active() ||
            !FeatureFaultGuard.available("player-control-scan"))return emptySequence()
        return PlayerControlCleaner.scanSteps(owner,gMasterOn && !(gRestoreControlsOnPause && gVideoPaused),
            { NativeUiContract.isVideoSeekBar(it) },{ bottom.isKnownFullSeriesEntry(it) },
            { bottom.isKnownBottomBackdrop(it) || bottom.isNativeVideoFeedBottomMask(it) },
            { v->legacyViews.owns(v) || isKnownShoppingTabView(v) },stillCurrent)
    }
    private fun scanIndependentPlayerControls(owner:Activity,stillCurrent:()->Boolean) {
        if (!stillCurrent() || gCurrentActivity!==owner || !PlayerControlCleaner.active()) return
        if(!FeatureFaultGuard.available("player-control-scan"))return
        FeatureFaultGuard.run("player-control-scan") {
            if(!stillCurrent() || gCurrentActivity!==owner)return@run
            PlayerControlCleaner.scan(owner, gMasterOn && !(gRestoreControlsOnPause && gVideoPaused),
                { NativeUiContract.isVideoSeekBar(it) }, { bottom.isKnownFullSeriesEntry(it) }, { bottom.isKnownBottomBackdrop(it) || bottom.isNativeVideoFeedBottomMask(it) },
                { v -> legacyViews.owns(v) || isKnownShoppingTabView(v) },stillCurrent)
        }
    }
    fun toggleControlReveal() {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val owner=gCurrentActivity ?: return
        if(!gMasterOn || owner.isFinishing || owner.isDestroyed ||
            NativePlaybackSession.currentFor(owner)==null || PageEnvironment.capture(owner).page==NativeBusinessResolver.Page.UNKNOWN)return
        val show=ControlRevealController.toggle(owner)
        NativeHomeHeaderCleaner.refresh()
        NativeBottomTabCleaner.refresh()
        NativeComposeCatalog.refresh()
        if(show)restoreAllControls()
        else reconcilePauseRestore()
        requestFullScan()
        firstDraw.request(full=true)
        LogUtil.info("播放控件临时显示: "+show)
        LogUtil.incr(if(show)"controlRevealShown" else "controlRevealHidden")
    }
    fun startPeriodicScan() {
        if(MessagePageBoundary.protected(gCurrentActivity))return
        firstDraw.request(full=true)
        uiScanScheduler.start(gCurrentActivity)
    }
    fun stopPeriodicScan() {
        ControlRevealController.clear()
        uiScanScheduler.stop()
        firstDraw.cancel()
        pendingPauseProbe=null
        mainHandler.removeCallbacks(pauseProbeTask)
        pauseRestoreTasks.cancel()
        pauseState.cancel()
        restorePauseForcedViews()
        viewport.cancel()
        seriesLayoutTasks.cancel()
        fullScan=null
        cleanupCoordinator.cancel()
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MINE_UI_SCAN)
        mineScanRevision++
        mineScanOwner.clear()
    }
    fun applyToCurrent() {
        mainHandler.post {
            firstDraw.request(full=true)
            scanAllWindows()
            uiScanScheduler.request()
        }
    }


    fun refreshShortVideoWindowLayout(act:Activity) {
        if(Looper.myLooper()!=Looper.getMainLooper() || current()!==act || act.isDestroyed || act.isFinishing)return
        // The native configuration callback has already run. Re-layout the real
        // page instead of invoking empty historical holder method names.
        act.window.peekDecorView()?.requestLayout()
        viewport.reconcile()
        requestFullScan()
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


    fun installNavigation(
        module: MainHook,
        classLoader: ClassLoader,
        pkg: String,
        bindingAudit: HookBindingAudit,
        registrar: NativeHookRegistrar,
    ) {
        NativePlayerNavigationHooks(
            mainHandler, current,
            { gMasterOn && gControlOn && !(gRestoreControlsOnPause && gVideoPaused) },
            ::keepNativeNavigation, navigation, bottom, viewport,
        ).install(module, classLoader, pkg, bindingAudit, registrar)
    }

    fun installNativePlayerUi(
        classLoader: ClassLoader,
        registrar: NativeHookRegistrar,
        scheduleDefaultSpeedApply: (String) -> Unit,
    ) {
        seriesToolbar.installNative(classLoader,registrar)
        NativePlayerUiHooks(::refreshVideoPauseState)
            .install(classLoader, registrar)
    }

    fun installViewHooks(
        module:MainHook,classLoader:ClassLoader,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar,
    ) {
        NativeViewHooks(
            navigation,
            ::onViewInflated,::onVisibilityChanged,::onViewAdded,
            { bottom.hasRebindEvidence() || PlayerControlCleaner.hasOwnedViews() },
            { item->if(bottom.hasRebindEvidence())bottom.beforeBind(item);PlayerControlCleaner.beforeBind(item) },
            ::onRecyclerBound,::onContentChanged,
        ).install(module,classLoader,bindingAudit,registrar)
        NativeRightControls.onRootChanged={ view->
            PlayerControlCleaner.nativeBindingChanged()
            requestFirstDraw(view,true)
        }
        NativePresentationRoles.install(classLoader,registrar) { view->
            if(PlayerControlCleaner.active()) {
                PlayerControlCleaner.nativeBindingChanged()
                requestFirstDraw(view,true)
                requestDirtyRoot(view)
            }
        }
        PlayerGuideCleaner.install(classLoader,registrar,current)
        MineUiCleaner.install(classLoader,registrar) { root->requestFirstDraw(root,true) }
    }

    private fun onContentChanged(view:View?) {
        if(Looper.myLooper()!=Looper.getMainLooper() || !gMasterOn || ViewMutationRegistry.isMutating() || MessagePageBoundary.protected(gCurrentActivity))return
        if(view!=null) {
            UiTraversalEngine.current()?.labelsChanged(view)
            PlayerGuideCleaner.observe(view)
            requestFirstDraw(view)
        }
    }

    private fun onViewInflated(result:Any?) {
        if (result is ViewGroup && gMasterOn && !MessagePageBoundary.protected(gCurrentActivity)) {
            if(Looper.myLooper()!=Looper.getMainLooper()) { requestDirtyRoot(result);return }
            val stillCurrent=captureHotViewRevision(result)
            if(!stillCurrent()) { if(!steadyPlayback())requestFullScan();return }
            requestFirstDraw(result)
            if(activeLegacyMask()==0 && seriesToolbar.guardMask()==0 && !gRestoreControlsOnPause)return
            if(UiWorkBudget.fastInteractive()) {
                UiWorkBudget.deferHotPath(2);requestDirtyRoot(result);return
            }
            LogUtil.incr("inflate")
            if(UiWorkBudget.busy()) { requestDirtyRoot(result);return }
            if(stillCurrent())requestDirtyRoot(result)
        }
    }

    private fun onVisibilityChanged(chain:XposedInterface.Chain):Any? {
        if (ViewMutationRegistry.isMutating() || Looper.myLooper()!=Looper.getMainLooper()) return chain.proceed()
        val view = chain.thisObject as? View
        val targetVisibility = chain.getArg(0) as? Int
        // The business boundary must precede existing visibility leases too.
        if(MessagePageBoundary.protectedView(view,gCurrentActivity))return chain.proceed()
        if(view!=null && targetVisibility!=null) {
            val replacement=ViewMutationRegistry.hostVisibility(view,targetVisibility)
            if(replacement!=null && replacement!=targetVisibility) {
                val args=chain.args.toTypedArray();args[0]=replacement
                val result=chain.proceed(args)
                FeatureFaultGuard.run("ad-layer-visibility-evidence") {
                    NativeAdLayerViews.recordConstrainedVisibility(view,targetVisibility,replacement)
                    NativeHomeHeaderCleaner.recordVisibility(view,targetVisibility,replacement)
                    NativeBottomTabCleaner.recordVisibility(view,targetVisibility,replacement)
                    NativeHomeNavigation.recordVisibility(view,targetVisibility,replacement)
                    PlayerControlCleaner.recordVisibility(view,targetVisibility,replacement)
                }
                return result
            }
        }

        if (!gMasterOn) return chain.proceed()
        if(targetVisibility!=View.VISIBLE || view==null)return chain.proceed()
        if(!NativeWindowRoots.acceptsHotView(gCurrentActivity,view))return chain.proceed()
        if(!(gControlOn || gPlayerOn || gProgressOff || gRefreshOff) &&
            !PlayerControlCleaner.active() && !SeriesEpisodeLabel.active() &&
            !PlayerTimelineOverlay.active() && !MineUiCleaner.active() && !gAdOn &&
            !gDisableShoppingMall)return chain.proceed()
        requestFirstDraw(view)
        if(!(gRestoreControlsOnPause && gVideoPaused) && !pauseUiPending) {
            val effective=FeatureFaultGuard.prepare("first-visible-native-control") {
                PlayerControlCleaner.claimFirstVisible(gCurrentActivity ?: return@prepare null,view,captureHotViewRevision(view))
            }
            if(effective!=null && effective!=targetVisibility) {
                val args=chain.args.toTypedArray();args[0]=effective
                val result=chain.proceed(args)
                com.yagay.xhongguo.FeatureTrace.route("first-visible-native-control",com.yagay.xhongguo.FeatureTrace.Stage.APPLIED,"native visibility constrained")
                return result
            }
        }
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
        if(MessagePageBoundary.protected(gCurrentActivity))return
        if(Looper.myLooper()!=Looper.getMainLooper()) { requestDirtyRoot(v);return }
        try {
            if(v!=null) {
                UiTraversalEngine.current()?.structureChanged(parent)
                PlayerGuideCleaner.observe(v)
                if(!NativeWindowRoots.acceptsHotView(gCurrentActivity,v) ||
                    (parent!=null && !NativeWindowRoots.acceptsHotView(gCurrentActivity,parent))) {
                    if(!steadyPlayback())requestFullScan();return
                }
                requestFirstDraw(v)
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
        if(item!=null && gMasterOn) {
            if(PlayerControlCleaner.active() && PlayerControlCleaner.rebindCandidate(item)) {
                PlayerControlCleaner.nativeBindingChanged()
                requestFirstDraw(item,true)
            } else requestFirstDraw(item)
        }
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
                    if(mask!=0)requestDirtyRoot(view)
                    else scanTreeRestore(view)
                    if(gCurrentActivity===activity)uiScanScheduler.request()
                }
            }
        }
    }

}
