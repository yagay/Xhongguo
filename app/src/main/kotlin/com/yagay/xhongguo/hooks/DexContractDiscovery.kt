package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import java.io.File
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.zip.ZipFile

/** One bounded APK worker. Each contract has an independent completed-cache
 * marker. Invalid/late-loaded bindings do not discard successful roles.
 * No class loading hook, native dependency or arbitrary method invocation. */
internal object DexContractDiscovery {
    private const val CACHE_SCHEMA="native-contract-roles-v30"
    private const val MAX_TOTAL=768L*1024*1024
    private val dexName=Regex("classes[0-9]*\\.dex")
    private data class Entry(val path:String,val name:String,val size:Long,val crc:Long)
    private data class Job(val pkg:String,val loader:ClassLoader,val complete:(Context,List<Method>,DexSignatureIndex.Popup?,DexSignatureIndex.QualitySelector?,DexSignatureIndex.QualityController?,List<String>,List<LiveFeedRoutes.Match>,String)->Unit)
    private data class Result(val methods:List<Method>,val popup:DexSignatureIndex.Popup?,
        val quality:DexSignatureIndex.QualitySelector?,val controller:DexSignatureIndex.QualityController?,
        val prepared:List<String>,val live:List<LiveFeedRoutes.Match>,val evidence:String,val retry:Boolean=false)
    private var job:Job?=null
    private var running=false
    private var finished=false
    private var attempts=0
    private var nextAttempt=0L
    @Synchronized fun arm(pkg:String,loader:ClassLoader,complete:(Context,List<Method>,DexSignatureIndex.Popup?,DexSignatureIndex.QualitySelector?,DexSignatureIndex.QualityController?,List<String>,List<LiveFeedRoutes.Match>,String)->Unit) {
        if(job==null)job=Job(pkg,loader,complete)
    }
    fun attach(context:Context) {
        val app=context.applicationContext ?: context
        val selected=synchronized(this) {
            val j=job ?: return
            if(running || finished || attempts>=3 || SystemClock.uptimeMillis()<nextAttempt ||
                app.packageName!=j.pkg || Application.getProcessName()!=j.pkg)return
            running=true;attempts++;j
        }
        Thread({
            val outcome=runCatching { resolve(app,selected.loader) }
            val result=outcome.getOrElse { Result(emptyList(),null,null,null,emptyList(),emptyList(),
                "DEX discovery failed: "+it.javaClass.simpleName,true) }
            FeatureTrace.route("video-double-tap",if(result.methods.isEmpty())Stage.MISSING else Stage.MATCHED,
                "candidates="+result.methods.size)
            FeatureTrace.route("danmaku-click-menu",if(result.popup==null)Stage.MISSING else Stage.MATCHED,
                result.popup?.encode().orEmpty())
            LogUtil.info("动态合同: "+result.evidence)
            Handler(Looper.getMainLooper()).post { publish(app,selected,result,0) }
        },"xh-dex-contract").apply { isDaemon=true;start() }
    }
    // A late registration exception is not evidence that APK discovery failed.
    // Reuse the exact resolved roles with a bounded main-thread retry schedule.
    private fun publish(app:Context,selected:Job,result:Result,round:Int) {
        var publicationFailed=false
        var registrationRetry=false
        try {
            selected.complete(app,result.methods,result.popup,result.quality,result.controller,result.prepared,result.live,result.evidence)
        } catch(e:Throwable) {
            publicationFailed=true
            registrationRetry=(e as? DiscoveredFeaturePublication.Pending)?.registrationRetry ?: true
            LogUtil.warn("动态合同发布失败: "+e.javaClass.simpleName)
            FeatureTrace.route("dex-contract-publication",Stage.ERROR,e.javaClass.simpleName)
        }
        if(publicationFailed && registrationRetry && round<4) {
            val delay=listOf(1_000L,5_000L,20_000L,65_000L)[round]
            Handler(Looper.getMainLooper()).postDelayed({ publish(app,selected,result,round+1) },delay)
            return
        }
        val retry=synchronized(this) {
            running=false
            finished=(!result.retry && !publicationFailed) || attempts>=3
            nextAttempt=SystemClock.uptimeMillis()+15000L
            !finished
        }
        if(retry)Handler(Looper.getMainLooper()).postDelayed({ attach(app) },15100L)
    }
    private fun resolve(ctx:Context,loader:ClassLoader):Result {
        val info=ctx.applicationInfo
        val files=(listOf(info.sourceDir)+info.splitSourceDirs.orEmpty()).distinct().sortedBy { File(it).name }
        val entries=ArrayList<Entry>()
        val fingerprint=MessageDigest.getInstance("SHA-256")
        fun add(value:String) { fingerprint.update(value.toByteArray(Charsets.UTF_8));fingerprint.update(0) }
        add(CACHE_SCHEMA);add(ctx.packageName)
        var total=0L
        for(path in files)ZipFile(File(path)).use { zip->
            val dex=zip.entries().asSequence().filter { !it.isDirectory && dexName.matches(it.name) }.sortedBy { it.name }.toList()
            for(entry in dex) {
                require(entry.size in 112L..(32L*1024*1024) && entry.crc>=0)
                total+=entry.size;require(total<=MAX_TOTAL && entries.size<128)
                add(File(path).name);add(entry.name);add(entry.size.toString());add(entry.crc.toString())
                entries.add(Entry(path,entry.name,entry.size,entry.crc))
            }
        }
        require(entries.isNotEmpty())
        val id=fingerprint.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        FeatureTrace.fingerprint(id)
        val prefs=ctx.getSharedPreferences("xhongguo_dex_contract_cache",Context.MODE_PRIVATE)
        val menuOwner=MoreMenuContract.resolve(loader)?.model?.name
        val hostOwner=NativeHostContractResolver.resolve(loader)?.wrapper?.name
        val same=prefs.getString("fingerprint",null)==id
        val completed=if(same)prefs.getStringSet("complete_roles",emptySet()).orEmpty() else emptySet()
        val invalid=linkedSetOf<String>()
        fun validate(names:Collection<String>)=names.sorted().mapNotNull { NativeDoubleTapContract.resolveDiscovered(loader,it) }.distinct()
        fun values(key:String,role:String):Set<String> = if(role in completed)prefs.getStringSet(key,emptySet()).orEmpty() else emptySet()
        fun encoded(key:String,role:String):String?=if(role in completed)prefs.getString(key,null) else null
        val ownersCached=values("owners","gesture")
        var verified=validate(ownersCached)
        if(verified.size!=ownersCached.size)invalid.add("gesture")
        val popupCached=encoded("popup","popup")
        var popup=popupCached?.let(DexSignatureIndex.Popup::decode)?.takeIf { DanmakuMenuCleaner.validate(loader,it) }
        if(popupCached!=null && popup==null)invalid.add("popup")
        val qualityCached=encoded("quality","selector")
        var quality=qualityCached?.let(DexSignatureIndex.QualitySelector::decode)?.takeIf { NativePlaybackQuality.validate(loader,it) }
        if(qualityCached!=null && quality==null)invalid.add("selector")
        val controllerCached=encoded("quality_controller","controller")
        var controller=controllerCached?.let(DexSignatureIndex.QualityController::decode)?.takeIf { c->
            quality?.let { NativePlaybackQuality.validateController(loader,c,it) }==true
        }
        if(controllerCached!=null && controller==null)invalid.add("controller")
        val preparedCached=values("quality_prepared","prepared")
        var prepared=preparedCached.sorted().filter { NativePlaybackQuality.validatePrepared(loader,it) }
        if(prepared.size!=preparedCached.size)invalid.add("prepared")
        var menu=encoded("menu_fields","menu-layout")?.split("|")
        if("menu-layout" in completed && (menuOwner==null || prefs.getString("menu_owner",null)!=menuOwner ||
            (menu!=null && !MoreMenuContract.acceptOrder(loader,menu))))invalid.add("menu-layout")
        val menuEntryCached=encoded("menu_entry","menu-entry")
        var menuEntry=menuEntryCached?.let(MoreMenuEntryRoles.Match::decode)?.takeIf {
            menuOwner!=null && prefs.getString("menu_owner",null)==menuOwner && NativeVideoMenuEntry.accept(loader,it)
        }
        if("menu-entry" in completed && (menuOwner==null || prefs.getString("menu_owner",null)!=menuOwner ||
            (menuEntryCached!=null && menuEntry==null)))invalid.add("menu-entry")
        val liveCached=values("live_routes","live-feed")
        var live=liveCached.mapNotNull(LiveFeedRoutes.Match::decode).filter { LiveFeedCleaner.resolve(loader,it)!=null }
        if(live.size!=liveCached.size || LiveFeedRoutes.unique(live).size!=live.size)invalid.add("live-feed")
        val liveRawCached=encoded("live_raw","live-raw")
        var liveRaw=liveRawCached?.let(LiveFeedRoutes.Match::decode)?.takeIf { LiveFeedCleaner.resolveRaw(loader,it)!=null }
        if(liveRawCached!=null && liveRaw==null)invalid.add("live-raw")
        val sidebarCached=encoded("sidebar_model","sidebar")
        var sidebar=sidebarCached?.let(SidebarModelContract.Match::decode)
            ?.takeIf { SidebarModelContract.accept(loader,it) }
        if(sidebarCached!=null && sidebar==null)invalid.add("sidebar")
        val shortcutsCached=encoded("mine_shortcuts","mine-shortcuts")
        var shortcuts=shortcutsCached?.let(MineShortcutRoles.Match::decode)?.takeIf { MineShortcutCleaner.accept(loader,it) }
        if(shortcutsCached!=null && shortcuts==null)invalid.add("mine-shortcuts")
        val mainDrawerCached=encoded("main_drawer","main-drawer")
        var mainDrawer=mainDrawerCached?.let(MainDrawerContract.Match::decode)?.takeIf { MainDrawerContract.accept(loader,it) }
        if(mainDrawerCached!=null && mainDrawer==null)invalid.add("main-drawer")
        val feedContinuityCached=encoded("feed_continuity","feed-continuity")
        var feedContinuity=feedContinuityCached?.let(FeedContinuityContract.Match::decode)?.takeIf { FeedContinuityContract.accept(loader,it) }
        if(feedContinuityCached!=null && feedContinuity==null)invalid.add("feed-continuity")
        val hotspotsCached=encoded("same_product_hotspots","same-product-hotspots")
        var hotspots=hotspotsCached?.let(SameProductHotspots.Match::decode)?.takeIf { SameProductHotspots.accept(loader,it) }
        if(hotspotsCached!=null && hotspots==null)invalid.add("same-product-hotspots")
        val extraOutputCached=encoded("extra_surface_output","extra-surface-output")
        var extraOutput=extraOutputCached?.let(ExtraSurfaceMiniBackend.OutputRole::decode)
            ?.takeIf { ExtraSurfaceMiniBackend.accept(loader,it) }
        if(extraOutputCached!=null && extraOutput==null)invalid.add("extra-surface-output")
        val feedAdCached=encoded("feed_ad","feed-ad")
        var feedAd=feedAdCached?.let(FeedAdCleaner.Match::decode)?.takeIf { FeedAdCleaner.accept(loader,it) }
        if(feedAdCached!=null && feedAd==null)invalid.add("feed-ad")
        val pauseAdCached=encoded("pause_ad_request","pause-ad-request")
        var pauseAd=pauseAdCached?.let(PauseAdRequestContract.Match::decode)?.takeIf { PauseAdRequestContract.accept(loader,it) }
        if(pauseAdCached!=null && pauseAd==null)invalid.add("pause-ad-request")
        val settingsRowCached=encoded("native_settings_row","native-settings-row")
        var settingsRow=settingsRowCached?.let(NativeSettingsRows.Match::decode)?.takeIf { NativeSettingsRows.accept(loader,it) }
        if(settingsRowCached!=null && settingsRow==null)invalid.add("native-settings-row")
        val feedRefreshCached=encoded("native_feed_manual_refresh",NativeFeedRefresh.ROUTE)
        var feedRefresh=feedRefreshCached?.let(NativeFeedRefresh.Match::decode)?.takeIf { NativeFeedRefresh.accept(loader,it) }
        if(feedRefreshCached!=null && feedRefresh==null)invalid.add(NativeFeedRefresh.ROUTE)
        val nativeTabCached=encoded("native_tab_switch",NativeTabSwitchContract.ROUTE)
        var nativeTab=nativeTabCached?.let(NativeTabSwitchContract.Match::decode)?.takeIf { NativeTabSwitchContract.accept(loader,it) }
        if(nativeTabCached!=null && nativeTab==null)invalid.add(NativeTabSwitchContract.ROUTE)
        val timelineCached=encoded("native_timeline_track",NativeTimelineContract.ROUTE)
        var timeline=timelineCached?.let(NativeTimelineContract.Match::decode)?.takeIf { NativeTimelineContract.accept(loader,it) }
        if(timelineCached!=null && timeline==null)invalid.add(NativeTimelineContract.ROUTE)
        val oledCached=encoded("native_oled_actions",NativeOledActions.ROUTE)
        var oled=oledCached?.let(NativeOledActions.Match::decode)?.takeIf { NativeOledActions.accept(loader,it) }
        if(oledCached!=null && oled==null)invalid.add(NativeOledActions.ROUTE)
        val episodeQueueCached=encoded("native_episode_queue",NativeEpisodeQueue.ROUTE)
        var episodeQueue=episodeQueueCached?.let(NativeEpisodeQueue.Match::decode)?.takeIf { NativeEpisodeQueue.accept(loader,it) }
        if(episodeQueueCached!=null && episodeQueue==null)invalid.add(NativeEpisodeQueue.ROUTE)
        val swipeCached=encoded("swipe_release","swipe-release")
        var swipe=swipeCached?.let(SwipeReleaseRoles.Match::decode)?.takeIf { NativeSwipeReleaseContract.accept(loader,it) }
        if(swipeCached!=null && swipe==null)invalid.add("swipe-release")
        val oldGeometryRole=prefs.getInt("swipe_geometry_role_revision",0)!=1
        if(oldGeometryRole && "swipe-geometry" in completed)invalid.add("swipe-geometry")
        val geometryCached=encoded("swipe_geometry","swipe-geometry").takeUnless { oldGeometryRole }
        var geometry=geometryCached?.let(SwipeGeometryRoles.Match::decode)?.takeIf { NativeSwipeGeometryContract.accept(loader,it) }
        if(geometryCached!=null && geometry==null)invalid.add("swipe-geometry")
        val bindingCached=encoded("model_binding","model-binding")
        var binding=bindingCached?.let(NativeModelBinding.Match::decode)
            ?.takeIf { NativeModelBinding.accept(loader,it) }
        if("model-binding" in completed && (hostOwner==null ||
            prefs.getString("binding_owner",null)!=hostOwner || (bindingCached!=null && binding==null)))
            invalid.add("model-binding")
        val oldPageRole=prefs.getInt("series_page_role_revision",0)!=1
        if(oldPageRole && "series-page" in completed)invalid.add("series-page")
        val pageCached=encoded("series_page","series-page").takeUnless { oldPageRole }
        var seriesPage=pageCached?.let(SeriesPageRoles.Match::decode)
            ?.takeIf { NativeSeriesPageContract.accept(loader,it) }
        if(pageCached!=null && seriesPage==null)invalid.add("series-page")
        val entryCached=encoded("native_entry","native-entry")
        var nativeEntry=entryCached?.let(NativeEntryRoles.Match::decode)?.takeIf { NativeEntryContract.accept(loader,it) }
        if(entryCached!=null && nativeEntry==null)invalid.add("native-entry")
        val exitCached=encoded("series_exit","series-exit")
        var seriesExit=exitCached?.let(SeriesExitRoles.Match::decode)?.takeIf { NativeSeriesExitContract.accept(loader,it) }
        if(exitCached!=null && seriesExit==null)invalid.add("series-exit")
        val renderCached=encoded("render_attach","render-attach")
        var renderAttach=renderCached?.let(NativeRenderAttachContract.Match::decode)?.takeIf { NativeRenderAttachContract.accept(loader,it) }
        if("render-attach" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner || (renderCached!=null && renderAttach==null)))invalid.add("render-attach")
        val modesCached=encoded("renderer_modes","renderer-modes")
        var rendererModes=modesCached?.let(NativeRendererModes.Match::decode)?.takeIf {
            hostOwner!=null && prefs.getString("binding_owner",null)==hostOwner && NativeRendererModes.accept(loader,it)
        }
        if("renderer-modes" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner ||
            (modesCached!=null && rendererModes==null)))invalid.add("renderer-modes")
        val surfaceCached=encoded("surface_flag","surface-flag")
        var surfaceFlag=surfaceCached?.let(SurfaceFlagRoles.Match::decode)?.takeIf { NativeSurfaceFlagContract.accept(loader,it) }
        if("surface-flag" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner || (surfaceCached!=null && surfaceFlag==null)))invalid.add("surface-flag")
        val radioCached=encoded("radio_mode","radio-mode")
        var radio=radioCached?.let(NativeRadioModeContract.Match::decode)?.takeIf {
            hostOwner!=null && prefs.getString("binding_owner",null)==hostOwner && NativeRadioModeContract.accept(loader,it)
        }
        if("radio-mode" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner ||
            (radioCached!=null && radio==null)))invalid.add("radio-mode")
        val videoShopReadCached=encoded("videoshop_engine_read",VideoShopEngineRead.ROUTE)
        var videoShopRead=videoShopReadCached?.let(VideoShopEngineRead.Match::decode)?.takeIf { VideoShopEngineRead.accept(loader,it) }
        if(videoShopReadCached!=null && videoShopRead==null)invalid.add(VideoShopEngineRead.ROUTE)
        val downloadCached=encoded("download_config",NativeDownloadConfig.ROUTE)
        var downloadConfig=downloadCached?.let(NativeDownloadConfig.Match::decode)?.takeIf { NativeDownloadConfig.accept(loader,it) }
        if(downloadCached!=null && downloadConfig==null)invalid.add(NativeDownloadConfig.ROUTE)
        val reused=DexRoleCache.reusable(completed,invalid)
        val requested=DexRoleCache.requested(reused,menuOwner!=null,hostOwner!=null)
        if(requested.isEmpty())return Result(verified,popup,quality,controller,prepared,live+listOfNotNull(liveRaw),
            "DEX role cache hit; revalidated="+reused.size,menuOwner==null || hostOwner==null)
        val done=reused.toMutableSet()
        val base=NativeDoubleTapContract.gestureBase(loader)?.name
        val owners=DexCandidatePool("gesture",24) { inventory->
            inventory.gestures.filter { NativeDoubleTapContract.matchesShape(it,base) }.map { it.name }
        }
        val popups=DexCandidatePool("popup",8) { it.popups }
        val qualities=DexCandidatePool("selector",8) { it.selectors }
        val controllers=DexCandidatePool("controller",8) { it.controllers }
        val preparedOwners=DexCandidatePool("prepared",24) { it.prepared }
        val menuLayouts=DexCandidatePool("menu-layout",8) { listOf(it.menuFields).filter { fields->fields.isNotEmpty() } }
        val menuEntries=DexCandidatePool("menu-entry",8) { it.moreMenuEntries }
        val menuImages=DexCandidatePool("menu-entry",16) { it.moreMenuImages }
        val liveRoutes=DexCandidatePool("live-feed",24) { it.liveRoutes }
        val rawConverters=DexCandidatePool("live-raw",8) { it.liveRawConverters }
        val sidebarModels=DexCandidatePool("sidebar",8) { it.sidebarModels }
        val mineShortcuts=DexCandidatePool("mine-shortcuts",8) { it.mineShortcuts }
        val mainDrawers=DexCandidatePool("main-drawer",8) { it.mainDrawers }
        val feedContinuityRoutes=DexCandidatePool("feed-continuity",8) { it.feedContinuity }
        val hotspotRoutes=DexCandidatePool("same-product-hotspots",8) { it.sameProductHotspots }
        val extraOutputs=DexCandidatePool("extra-surface-output",8) { it.extraSurfaceOutputs }
        val extraSdk=DexCandidatePool("extra-surface-output",4) { it.extraSurfaceSdk }
        val feedAds=DexCandidatePool("feed-ad",8) { it.feedAdQueues }
        val pauseAds=DexCandidatePool("pause-ad-request",8) { it.pauseAdRequests }
        val settingsLists=DexCandidatePool("native-settings-row",8) { it.nativeSettingsLists }
        val settingsRows=DexCandidatePool("native-settings-row",8) { it.nativeSettingsRows }
        val feedRefreshGates=DexCandidatePool(NativeFeedRefresh.ROUTE,8) { it.nativeFeedRefresh }
        val nativeTabSwitches=DexCandidatePool(NativeTabSwitchContract.ROUTE,8) { it.nativeTabSwitches }
        val nativeTimelines=DexCandidatePool(NativeTimelineContract.ROUTE,8) { it.nativeTimelines }
        val nativeOled=DexCandidatePool(NativeOledActions.ROUTE,8) { it.nativeOledActions }
        val episodeQueues=DexCandidatePool(NativeEpisodeQueue.ROUTE,8) { it.nativeEpisodeQueues }
        val videoShopReads=DexCandidatePool(VideoShopEngineRead.ROUTE,8) { it.videoShopEngineReads }
        val downloads=DexCandidatePool(NativeDownloadConfig.ROUTE,8) { it.downloadConfigs }
        val modelBindings=DexCandidatePool("model-binding",8) { it.modelBindings }
        val swipeResets=DexCandidatePool("swipe-release",8) { it.swipeEvidence.resets }
        val swipeSwitches=DexCandidatePool("swipe-release",8) { it.swipeEvidence.switches }
        val swipeGeometry=DexCandidatePool("swipe-geometry",8) { it.swipeGeometry }
        val pageActivities=DexCandidatePool("series-page",8) { it.seriesPageEvidence.activities }
        val pagePresenters=DexCandidatePool("series-page",8) { it.seriesPageEvidence.presenters }
        val pageListeners=DexCandidatePool("series-page-listener",8) { it.seriesPageEvidence.listeners }
        val entryRoles=DexCandidatePool("native-entry",8) { it.nativeEntryEvidence.entries }
        val entryAdapters=DexCandidatePool("native-entry",8) { it.nativeEntryEvidence.adapters }
        val exitTransfers=DexCandidatePool("series-exit",8) { it.seriesExitEvidence.transfers }
        val exitManagers=DexCandidatePool("series-exit",8) { it.seriesExitEvidence.managers }
        val exitExtras=DexCandidatePool("series-exit",8) { it.seriesExitEvidence.extras }
        val renderAttaches=DexCandidatePool("render-attach",8) { it.renderAttach }
        val renderModes=DexCandidatePool("renderer-modes",8) { it.rendererModes }
        val surfaceFlags=DexCandidatePool("surface-flag",8) { it.surfaceFlags }
        val radioModes=DexCandidatePool("radio-mode",8) { it.radioModes }
        val pools:List<DexCandidatePool<*>> = listOf(owners,popups,qualities,controllers,preparedOwners,
            menuLayouts,liveRoutes,sidebarModels,modelBindings,swipeResets,swipeSwitches,swipeGeometry,pageActivities,pagePresenters,entryRoles,entryAdapters,
            exitTransfers,exitManagers,exitExtras,renderAttaches,renderModes,surfaceFlags,radioModes,mineShortcuts,mainDrawers,
            feedContinuityRoutes,rawConverters,menuEntries,menuImages,hotspotRoutes,extraOutputs,extraSdk,feedAds,pauseAds,
            settingsLists,settingsRows,feedRefreshGates,videoShopReads,downloads,nativeTabSwitches,nativeTimelines,nativeOled,episodeQueues)
        val failed=linkedSetOf<String>()
        val scanStarted=SystemClock.uptimeMillis()
        runCatching {
            for((path,group) in entries.groupBy { it.path })ZipFile(File(path)).use { zip->
                for(record in group) {
                    val active=requested-failed
                    if(active.isEmpty())break
                    val entry=zip.getEntry(record.name) ?: error("DEX changed")
                    require(entry.size==record.size && entry.crc==record.crc)
                    val data=zip.getInputStream(entry).use { stream->
                        val bytes=ByteArray(record.size.toInt())
                        var n=0
                        while(n<bytes.size) { val read=stream.read(bytes,n,bytes.size-n);require(read>0);n+=read }
                        require(stream.read()==-1);bytes
                    }
                    val inventory=runCatching { DexSignatureIndex.inventory(data,menuOwner,active,hostOwner) }.getOrNull()
                    if(inventory==null) { failed.addAll(active);continue }
                    failed.addAll(inventory.failed)
                    for(pool in pools)if(pool.id in active)pool.collect(inventory,failed)
                    if("series-page" in active) {
                        if(!inventory.seriesPageEvidence.listenersComplete)failed.add(pageListeners.id)
                        pageListeners.collect(inventory,failed)
                    }
                }
            }
        }.onFailure { failed.addAll(requested);LogUtil.warn("DEX inventory failed "+it.javaClass.simpleName) }
        val outcomes=linkedMapOf<String,DexRoleCache.Outcome>()
        for(role in reused) {
            val saved=prefs.getString("outcome:"+role,null)
            saved?.let { runCatching { DexRoleCache.Outcome.valueOf(it) }.getOrNull() }
                ?.let { outcomes[role]=it }
        }
        fun complete(role:String,valid:Boolean,candidates:Int=1,matched:Boolean=valid) {
            val outcome=DexRoleCache.outcome(role in failed,valid,candidates,matched)
            outcomes[role]=outcome
            if(outcome.terminal)done.add(role)
        }
        if("gesture" in requested) {
            verified=if("gesture" in failed)emptyList() else validate(owners.values())
            complete("gesture",base!=null && verified.size==owners.size(),if(owners.size()==0)0 else 1,verified.isNotEmpty())
        }
        if("popup" in requested) {
            popup=popups.unique(failed) { DanmakuMenuCleaner.validate(loader,it) }
            complete("popup",popups.size()!=1 || popup!=null,popups.size(),popup!=null)
        }
        if("selector" in requested) {
            quality=qualities.unique(failed) { NativePlaybackQuality.validate(loader,it) }
            complete("selector",qualities.size()!=1 || quality!=null,qualities.size(),quality!=null)
        }
        if("controller" in requested) {
            controller=controllers.unique(failed) { c->
                quality?.let { NativePlaybackQuality.validateController(loader,c,it) }==true
            }
            complete("controller","selector" in done && (controllers.size()!=1 || controller!=null || quality==null),
                if(quality==null)0 else controllers.size(),controller!=null)
        }
        if("prepared" in requested) {
            prepared=if("prepared" in failed)emptyList() else preparedOwners.values().sorted().filter { NativePlaybackQuality.validatePrepared(loader,it) }
            complete("prepared",prepared.size==preparedOwners.size(),if(preparedOwners.size()==0)0 else 1,prepared.isNotEmpty())
        }
        if("menu-layout" in requested) {
            menu=menuLayouts.unique(failed) { MoreMenuContract.acceptOrder(loader,it) }
            complete("menu-layout",menuLayouts.size()!=1 || menu!=null,menuLayouts.size(),menu!=null)
            FeatureTrace.route("video-menu-cleaner",if(menu!=null)Stage.MATCHED else Stage.MISSING,"constructor field order DEX")
        }
        if("menu-entry" in requested) {
            val candidates=if("menu-entry" in failed)emptyList() else MoreMenuEntryRoles.join(menuEntries.values(),menuImages.values())
            menuEntry=candidates.singleOrNull()?.takeIf { NativeVideoMenuEntry.accept(loader,it) }
            complete("menu-entry",candidates.size!=1 || menuEntry!=null,candidates.size,menuEntry!=null)
            FeatureTrace.route("video-menu-settings",if(menuEntry!=null)Stage.MATCHED else Stage.MISSING,"native external action and bitmap roles")
        }
        if("live-feed" in requested) {
            val unique=LiveFeedRoutes.unique(liveRoutes.values())
            live=if("live-feed" in failed)emptyList() else unique.filter { LiveFeedCleaner.resolve(loader,it)!=null }
            complete("live-feed",live.size==unique.size,
                if(liveRoutes.size()==0)0 else if(unique.isEmpty())2 else 1,live.isNotEmpty())
        }
        if("live-raw" in requested) {
            liveRaw=rawConverters.unique(failed) { LiveFeedCleaner.resolveRaw(loader,it)!=null }
            complete("live-raw",rawConverters.size()!=1 || liveRaw!=null,rawConverters.size(),liveRaw!=null)
            FeatureTrace.route("liveRawData",if(liveRaw!=null)Stage.MATCHED else Stage.MISSING,"raw model conversion roles")
        }
        if("sidebar" in requested) {
            sidebar=sidebarModels.unique(failed) { SidebarModelContract.accept(loader,it) }
            complete("sidebar",sidebarModels.size()!=1 || sidebar!=null,sidebarModels.size(),sidebar!=null)
            FeatureTrace.route("mine-native-drawer",if(sidebar!=null)Stage.MATCHED else Stage.MISSING,"serializer field roles DEX")
        }
        if("mine-shortcuts" in requested) {
            shortcuts=mineShortcuts.unique(failed) { MineShortcutCleaner.accept(loader,it) }
            complete("mine-shortcuts",mineShortcuts.size()!=1 || shortcuts!=null,mineShortcuts.size(),shortcuts!=null)
            FeatureTrace.route("mine-native-shortcuts",if(shortcuts!=null)Stage.MATCHED else Stage.MISSING,"DEX presentation and dispatch roles")
        }
        if("main-drawer" in requested) {
            mainDrawer=mainDrawers.unique(failed) { MainDrawerContract.accept(loader,it) }
            complete("main-drawer",mainDrawers.size()!=1 || mainDrawer!=null,mainDrawers.size(),mainDrawer!=null)
        }
        if("feed-continuity" in requested) {
            feedContinuity=feedContinuityRoutes.unique(failed) { FeedContinuityContract.accept(loader,it) }
            complete("feed-continuity",feedContinuityRoutes.size()!=1 || feedContinuity!=null,feedContinuityRoutes.size(),feedContinuity!=null)
        }
        if("model-binding" in requested) {
            binding=modelBindings.unique(failed) { NativeModelBinding.accept(loader,it) }
            complete("model-binding",modelBindings.size()!=1 || binding!=null,modelBindings.size(),binding!=null)
            FeatureTrace.route("media-native-model-change",if(binding!=null)Stage.MATCHED else Stage.MISSING,"bindVideoData DEX")
        }
        if("swipe-release" in requested) {
            val matches=if("swipe-release" in failed)emptyList()
                else SwipeReleaseRoles.join(swipeResets.values(),swipeSwitches.values())
            if(matches.size>8)failed.add("swipe-release")
            swipe=if("swipe-release" in failed)null else matches.singleOrNull()?.takeIf { NativeSwipeReleaseContract.accept(loader,it) }
            complete("swipe-release",matches.size!=1 || swipe!=null,matches.size,swipe!=null)
        }
        if("swipe-geometry" in requested) {
            geometry=swipeGeometry.unique(failed) { NativeSwipeGeometryContract.accept(loader,it) }
            complete("swipe-geometry",swipeGeometry.size()!=1 || geometry!=null,swipeGeometry.size(),geometry!=null)
        }
        if("series-page" in requested) {
            val matches=if("series-page" in failed)emptyList() else
                SeriesPageRoles.join(pageActivities.values(),pagePresenters.values(),
                    if(pageListeners.id in failed)emptySet() else pageListeners.values())
            seriesPage=matches.singleOrNull()?.takeIf { NativeSeriesPageContract.accept(loader,it) }
            complete("series-page",matches.size!=1 || seriesPage!=null,matches.size,seriesPage!=null)
            FeatureTrace.route("native-series-page-contract",if(seriesPage!=null)Stage.MATCHED else Stage.MISSING,
                "outer page back-entry and key roles")
        }
        if("native-entry" in requested) {
            val matches=if("native-entry" in failed)emptyList() else NativeEntryRoles.join(entryRoles.values(),entryAdapters.values())
            nativeEntry=matches.singleOrNull()?.takeIf { NativeEntryContract.accept(loader,it) }
            complete("native-entry",matches.size!=1 || nativeEntry!=null,matches.size,nativeEntry!=null)
            FeatureTrace.route("continuity-native-entry-contract",if(nativeEntry!=null)Stage.MATCHED else Stage.MISSING,
                "entry/cache/restore/current-player DEX")
        }
        if("series-exit" in requested) {
            val matches=if("series-exit" in failed)emptyList() else SeriesExitRoles.join(exitTransfers.values(),exitManagers.values(),exitExtras.values())
            seriesExit=matches.singleOrNull()?.takeIf { NativeSeriesExitContract.accept(loader,it) }
            complete("series-exit",matches.size!=1 || seriesExit!=null,matches.size,seriesExit!=null)
            FeatureTrace.route("native-series-mini-contract",if(seriesExit!=null)Stage.MATCHED else Stage.MISSING,
                "exit/prepare/manager/transport DEX")
        }
        if("render-attach" in requested) {
            renderAttach=renderAttaches.unique(failed) { NativeRenderAttachContract.accept(loader,it) }
            complete("render-attach",renderAttaches.size()!=1 || renderAttach!=null,renderAttaches.size(),renderAttach!=null)
            FeatureTrace.route("unified-native-host-normal-attach",if(renderAttach!=null)Stage.MATCHED else Stage.MISSING,"shared factory and mode roles DEX")
        }
        if("renderer-modes" in requested) {
            rendererModes=renderModes.unique(failed) { NativeRendererModes.accept(loader,it) }
            complete("renderer-modes",renderModes.size()!=1 || rendererModes!=null,renderModes.size(),rendererModes!=null)
        }
        if("surface-flag" in requested) {
            val candidates=surfaceFlags.values().filter { NativeSurfaceFlagContract.correspondsToExit(loader,it) }
            surfaceFlag=if("surface-flag" in failed)null else candidates.singleOrNull()?.takeIf { NativeSurfaceFlagContract.accept(loader,it) }
            val dependencyReady="series-exit" in done
            complete("surface-flag",dependencyReady && (candidates.size!=1 || surfaceFlag!=null),candidates.size,surfaceFlag!=null)
            FeatureTrace.route("continuity-surface-contract",if(surfaceFlag!=null)Stage.MATCHED else Stage.MISSING,"native exit role and exact boolean propagation")
        }
        if("radio-mode" in requested) {
            radio=radioModes.unique(failed) { NativeRadioModeContract.accept(loader,it) }
            complete("radio-mode",radioModes.size()!=1 || radio!=null,radioModes.size(),radio!=null)
        }
        if("same-product-hotspots" in requested) {
            hotspots=hotspotRoutes.unique(failed) { SameProductHotspots.accept(loader,it) }
            complete("same-product-hotspots",hotspotRoutes.size()!=1 || hotspots!=null,hotspotRoutes.size(),hotspots!=null)
        }
        if("extra-surface-output" in requested) {
            extraOutput=if(extraSdk.size()==1)extraOutputs.unique(failed) { ExtraSurfaceMiniBackend.accept(loader,it) } else null
            complete("extra-surface-output",extraOutputs.size()!=1 || extraOutput!=null,extraOutputs.size(),extraOutput!=null)
        }
        if("feed-ad" in requested) {
            feedAd=feedAds.unique(failed) { FeedAdCleaner.accept(loader,it) }
            complete("feed-ad",feedAds.size()!=1 || feedAd!=null,feedAds.size(),feedAd!=null)
        }
        if("pause-ad-request" in requested) {
            pauseAd=pauseAds.unique(failed) { PauseAdRequestContract.accept(loader,it) }
            complete("pause-ad-request",pauseAds.size()!=1 || pauseAd!=null,pauseAds.size(),pauseAd!=null)
        }
        if("native-settings-row" in requested) {
            val candidates=NativeSettingsRows.join(settingsLists.values(),settingsRows.values())
            settingsRow=if("native-settings-row" in failed)null
                else candidates.singleOrNull()?.takeIf { NativeSettingsRows.accept(loader,it) }
            complete("native-settings-row",candidates.size!=1 || settingsRow!=null,candidates.size,settingsRow!=null)
        }
        if(NativeFeedRefresh.ROUTE in requested) {
            feedRefresh=feedRefreshGates.unique(failed) { NativeFeedRefresh.accept(loader,it) }
            complete(NativeFeedRefresh.ROUTE,feedRefreshGates.size()!=1 || feedRefresh!=null,
                feedRefreshGates.size(),feedRefresh!=null)
        }
        if(NativeTabSwitchContract.ROUTE in requested) {
            nativeTab=nativeTabSwitches.unique(failed) { NativeTabSwitchContract.accept(loader,it) }
            complete(NativeTabSwitchContract.ROUTE,nativeTabSwitches.size()!=1 || nativeTab!=null,
                nativeTabSwitches.size(),nativeTab!=null)
        }
        if(NativeTimelineContract.ROUTE in requested) {
            timeline=nativeTimelines.unique(failed) { NativeTimelineContract.accept(loader,it) }
            complete(NativeTimelineContract.ROUTE,nativeTimelines.size()!=1 || timeline!=null,nativeTimelines.size(),timeline!=null)
        }
        if(NativeOledActions.ROUTE in requested) {
            oled=nativeOled.unique(failed) { NativeOledActions.accept(loader,it) }
            complete(NativeOledActions.ROUTE,nativeOled.size()!=1 || oled!=null,nativeOled.size(),oled!=null)
        }
        if(NativeEpisodeQueue.ROUTE in requested) {
            episodeQueue=episodeQueues.unique(failed) { NativeEpisodeQueue.accept(loader,it) }
            complete(NativeEpisodeQueue.ROUTE,episodeQueues.size()!=1 || episodeQueue!=null,episodeQueues.size(),episodeQueue!=null)
        }
        if(VideoShopEngineRead.ROUTE in requested) {
            videoShopRead=videoShopReads.unique(failed) { VideoShopEngineRead.accept(loader,it) }
            complete(VideoShopEngineRead.ROUTE,videoShopReads.size()!=1 || videoShopRead!=null,
                videoShopReads.size(),videoShopRead!=null)
        }
        if(NativeDownloadConfig.ROUTE in requested) {
            downloadConfig=downloads.unique(failed) { NativeDownloadConfig.accept(loader,it) }
            complete(NativeDownloadConfig.ROUTE,downloads.size()!=1 || downloadConfig!=null,downloads.size(),downloadConfig!=null)
        }
        val editor=prefs.edit()
        if(!same)editor.clear()
        for((role,outcome) in outcomes)editor.putString("outcome:"+role,outcome.name)
        editor.putString("fingerprint",id).putStringSet("complete_roles",done.toSet())
            .putStringSet("owners",verified.map { it.declaringClass.name }.toSet())
            .putString("popup",popup?.encode()).putString("quality",quality?.encode())
            .putString("quality_controller",controller?.encode()).putStringSet("quality_prepared",prepared.toSet())
            .putString("menu_owner",menuOwner).putString("menu_fields",menu?.joinToString("|")).putString("menu_entry",menuEntry?.encode())
            .putStringSet("live_routes",live.map { it.encode() }.toSet()).putString("live_raw",liveRaw?.encode())
            .putString("sidebar_model",sidebar?.encode()).putString("mine_shortcuts",shortcuts?.encode())
            .putString("main_drawer",mainDrawer?.encode())
            .putString("feed_continuity",feedContinuity?.encode())
            .putString("same_product_hotspots",hotspots?.encode())
            .putString("extra_surface_output",extraOutput?.encode())
            .putString("feed_ad",feedAd?.encode())
            .putString("pause_ad_request",pauseAd?.encode())
            .putString("native_settings_row",settingsRow?.encode())
            .putString("native_feed_manual_refresh",feedRefresh?.encode())
            .putString("native_tab_switch",nativeTab?.encode())
            .putString("native_timeline_track",timeline?.encode())
            .putString("native_oled_actions",oled?.encode())
            .putString("native_episode_queue",episodeQueue?.encode())
            .putString("videoshop_engine_read",videoShopRead?.encode()).putString("download_config",downloadConfig?.encode())
            .putString("binding_owner",hostOwner).putString("model_binding",binding?.encode())
            .putString("swipe_release",swipe?.encode())
            .putInt("swipe_geometry_role_revision",1).putString("swipe_geometry",geometry?.encode())
            .putInt("series_page_role_revision",1)
            .putString("series_page",seriesPage?.encode()).putString("native_entry",nativeEntry?.encode())
            .putString("series_exit",seriesExit?.encode()).putString("render_attach",renderAttach?.encode())
            .putString("renderer_modes",rendererModes?.encode()).putString("surface_flag",surfaceFlag?.encode())
            .putString("radio_mode",radio?.encode()).apply()
        for((role,outcome) in outcomes)FeatureTrace.route("dex-contract:"+role,
            if(outcome==DexRoleCache.Outcome.MATCHED)Stage.MATCHED else Stage.MISSING,outcome.name)
        val unresolved=requested-done
        if(unresolved.isNotEmpty())LogUtil.warn("动态合同待验证: "+unresolved.joinToString())
        return Result(verified,popup,quality,controller,prepared,live+listOfNotNull(liveRaw),
            "DEX fingerprint="+id.take(12)+" reused="+reused.size+" requested="+requested.size+
                " complete="+done.size+" inspected="+entries.size+" ms="+(SystemClock.uptimeMillis()-scanStarted),
            unresolved.isNotEmpty() || menuOwner==null || hostOwner==null)
    }
}
