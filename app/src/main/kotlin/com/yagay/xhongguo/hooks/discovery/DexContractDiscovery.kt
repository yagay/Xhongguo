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
    private const val CACHE_SCHEMA="native-contract-roles-v33"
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
    private val retryHandler=Handler(Looper.getMainLooper())
    private var retryQueued=false
    @Synchronized fun arm(pkg:String,loader:ClassLoader,complete:(Context,List<Method>,DexSignatureIndex.Popup?,DexSignatureIndex.QualitySelector?,DexSignatureIndex.QualityController?,List<String>,List<LiveFeedRoutes.Match>,String)->Unit) {
        if(job==null)job=Job(pkg,loader,complete)
    }
    private fun retryDelay():Long=if(attempts<=1)60_000L else 180_000L
    private fun queueRetry(app:Context,delay:Long) {
        synchronized(this) { if(retryQueued || finished)return;retryQueued=true }
        retryHandler.postDelayed({
            synchronized(this) { retryQueued=false }
            val owner=NativePlaybackSession.owner()
            if(owner!=null && NativePlaybackSession.pausedFor(owner)==false)queueRetry(app,30_000L)
            else attach(app)
        },delay)
    }
    fun attach(context:Context) {
        val app=context.applicationContext ?: context
        val selected=synchronized(this) {
            val j=job ?: return
            if(running || finished || attempts>=3 || SystemClock.uptimeMillis()<nextAttempt ||
                app.packageName!=j.pkg || Application.getProcessName()!=j.pkg)return
            if(attempts>0) {
                val owner=NativePlaybackSession.owner()
                if(owner!=null && NativePlaybackSession.pausedFor(owner)==false) {
                    queueRetry(app,30_000L);return
                }
            }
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
            val pending=e as? DiscoveredFeaturePublication.Pending
            if(pending!=null) {
                LogUtil.warn("动态合同发布待完成: "+pending.results.entries.joinToString { (id,result)->"$id=${result.state}:${result.detail}" })
                for((id,result) in pending.results)FeatureTrace.route(id,
                    if(result.state==HookPortResult.State.FAILED)Stage.ERROR else Stage.MISSING,result.detail)
            } else {
                val frames=e.stackTrace.take(8).joinToString(" <- ") { "${it.className}.${it.methodName}:${it.lineNumber}" }
                LogUtil.warn("动态合同发布异常: "+e.javaClass.name+" "+frames)
                FeatureTrace.route("dex-contract-publication",Stage.ERROR,e.javaClass.name+" "+frames)
            }
        }
        if(publicationFailed && registrationRetry && round<4) {
            val delay=listOf(1_000L,5_000L,20_000L,65_000L)[round]
            Handler(Looper.getMainLooper()).postDelayed({ publish(app,selected,result,round+1) },delay)
            return
        }
        val retry=synchronized(this) {
            running=false
            finished=(!result.retry && !publicationFailed) || attempts>=3
            nextAttempt=SystemClock.uptimeMillis()+retryDelay()
            !finished
        }
        if(retry)queueRetry(app,retryDelay()+100L)
    }
    private data class ApkIdentity(val fingerprint:String,val entries:List<Entry>)
    private fun apkIdentity(ctx:Context):ApkIdentity {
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
        return ApkIdentity(id,entries)
    }
    private fun cache(ctx:Context)=ctx.getSharedPreferences(if (com.yagay.xhongguo.ModuleIdentity.original) "xhongguo_dex_contract_cache" else "xhongguo_dex_contract_cache_lsposed",Context.MODE_PRIVATE)
    private var presentationBootstrapAttempted=false
    @Volatile private var priorityPresentation:((ClassLoader)->Unit)?=null
    private const val MINE_REVISION=4
    private val priorityAttempted=java.util.concurrent.atomic.AtomicBoolean(false)
    /** Two user-facing first-draw contracts are published before the rest of
     * the inventory. A warm APK needs only metadata and reflective validation. */
    fun bootstrapPresentation(ctx:Context,loader:ClassLoader,module:com.yagay.xhongguo.MainHook,audit:HookBindingAudit) {
        if(Looper.myLooper()!=Looper.getMainLooper() || ctx.packageName!=TargetNames.CN_PACKAGE ||
            Application.getProcessName()!=ctx.packageName || presentationBootstrapAttempted)return
        presentationBootstrapAttempted=true
        priorityPresentation={ activeLoader->
            NativeHomePagerFilter.installDiscoveredResponse(activeLoader)
            NativeMineMenu.installShortcuts(module,activeLoader,audit)
        }
        runCatching {
            val prefs=cache(ctx)
            val identity=apkIdentity(ctx)
            if(prefs.getString("fingerprint",null)==identity.fingerprint) {
                val complete=prefs.getStringSet("complete_roles",emptySet()).orEmpty()
                val role=NativeHomePagerFilter.RESPONSE_ROUTE
                if(role in complete) {
                    prefs.getString(DexRoleCache.storageKey(role),null)?.let(NativeHomePagerFilter.ResponseMatch::decode)
                        ?.let { NativeHomePagerFilter.acceptResponse(loader,it) }
                }
                if("mine-shortcuts" in complete && prefs.getInt("rule_revision:mine-shortcuts",0)==MINE_REVISION) {
                    prefs.getString(DexRoleCache.storageKey("mine-shortcuts"),null)?.let(MineShortcutRoles.Match::decode)
                        ?.let { MineShortcutCleaner.accept(loader,it) }
                }
            }
            priorityPresentation?.invoke(loader)
            LogUtil.info("展示合同启动预验证: home="+NativeHomePagerFilter.responseReady(loader)+" mine="+NativeMineMenu.shortcutsBound)
        }.onFailure { LogUtil.warn("展示合同启动预验证失败 "+it.javaClass.simpleName) }
    }
    /** Cold path runs on the existing DEX worker, not the main thread. Complete
     * the two narrow semantic queries before full inventory/other roles. */
    private fun prioritizePresentation(identity:ApkIdentity,loader:ClassLoader) {
        val publisher=priorityPresentation ?:return
        val home=NativeHomePagerFilter.RESPONSE_ROUTE
        val mine="mine-shortcuts"
        val needed=linkedSetOf<String>()
        if(!NativeHomePagerFilter.responseReady(loader))needed.add(home)
        if(!NativeMineMenu.shortcutsBound)needed.add(mine)
        if(needed.isEmpty() || !priorityAttempted.compareAndSet(false,true))return
        val homeMatches=linkedSetOf<NativeHomePagerFilter.ResponseMatch>()
        val mineMatches=linkedSetOf<MineShortcutRoles.Match>()
        val failed=linkedSetOf<String>()
        runCatching {
            for((path,entries) in identity.entries.groupBy { it.path })ZipFile(File(path)).use { zip->
                for(entry in entries) {
                    val active=needed-failed
                    if(active.isEmpty())break
                    val item=zip.getEntry(entry.name) ?:error("DEX changed")
                    require(item.size==entry.size && item.crc==entry.crc)
                    val inventory=zip.getInputStream(item).use { DexSignatureIndex.inventory(it.readBytes(),requested=active) }
                    failed.addAll(inventory.failed)
                    homeMatches.addAll(inventory.homePagerResponses)
                    mineMatches.addAll(inventory.mineShortcuts)
                    require(homeMatches.size<=8 && mineMatches.size<=8)
                }
            }
            if(home in needed && home !in failed)homeMatches.singleOrNull()?.let { NativeHomePagerFilter.acceptResponse(loader,it) }
            if(mine in needed && mine !in failed)mineMatches.singleOrNull()?.let { MineShortcutCleaner.accept(loader,it) }
            Handler(Looper.getMainLooper()).post {
                publisher(loader)
                LogUtil.info("展示合同优先发布: home="+NativeHomePagerFilter.responseReady(loader)+" mine="+NativeMineMenu.shortcutsBound)
            }
        }.onFailure { LogUtil.warn("展示合同优先扫描失败 "+it.javaClass.simpleName) }
    }
    private fun resolve(ctx:Context,loader:ClassLoader):Result {
        val identity=apkIdentity(ctx)
        prioritizePresentation(identity,loader)
        val id=identity.fingerprint
        val entries=identity.entries
        val savedAdOwners=if(cache(ctx).getString("ad-implementation-fingerprint",null)==id &&
            cache(ctx).getInt("ad-implementation-schema",0)==4 &&
            cache(ctx).getInt("ad-implementation-dex-count",-1)==entries.size)
            cache(ctx).getStringSet("ad-implementation-owners",emptySet()).orEmpty() else emptySet()
        val discoveredAdOwners=linkedSetOf<String>()
        val needsAdScan=savedAdOwners.isEmpty()
        val promoOwners=linkedSetOf<String>()
        val feedPorts=linkedSetOf<String>()
        var feedFailed=false
        FeedDelivery.ports=if(needsAdScan) emptySet() else cache(ctx).getStringSet("feed-delivery",emptySet()).orEmpty().toSet()
        PromotionRoutes.commentOwner=null
        if(!needsAdScan) {
            PromotionRoutes.commentOwner=cache(ctx).getString("ad-comment-owner",null)
            NativeAdCleaner.discoveredOwners=savedAdOwners.toSet()
        }
        var promoFailed=false
        var adScanFailed=false
        var adScanned=0

        FeatureTrace.fingerprint(id)
        val prefs=cache(ctx)
        val menuOwner=MoreMenuContract.resolve(loader)?.model?.name
        val hostOwner=NativeHostContractResolver.resolve(loader)?.wrapper?.name
        val same=prefs.getString("fingerprint",null)==id
        val completed=if(same)prefs.getStringSet("complete_roles",emptySet()).orEmpty() else emptySet()
        val invalid=DexRoleCache.invalidOutcomes(completed) { role->prefs.getString("outcome:"+role,null) }.toMutableSet()
        // Physical contract revisions are independent of the APK fingerprint.
        // A changed rule invalidates both positive and negative cached outcomes.
        val roleRevisions=mapOf(
            "menu-layout" to 2,"menu-entry" to 8,
            "mine-shortcuts" to MINE_REVISION,NativeComposeCatalog.ROUTE to 2,
            NativeCatalogEpisode.ROUTE to 2,NativeSettingsRows.ROUTE to 2,
            DynamicPromoPolicy.MINE_ROUTE to 2,
            BottomCommercePromoContract.ROUTE to 2,BottomCommercePromoContract.KMP_RENDER_ROUTE to 2,
            "series-exit" to 2,"surface-flag" to 2,"feed-continuity" to 2,
            "native-entry" to 2,NativeCommentAction.ROUTE to 2,
            NativeMineBadgePorts.Kind.DOT.route to 3,NativeMineBadgePorts.Kind.SIDEBAR.route to 2,NativeMineBadgeAction.ROUTE to 2,
            DynamicPromoPolicy.COUPON_ROUTE to 2,NativeOledActions.ROUTE to 2
        )
        for((role,revision) in roleRevisions) {
            if(prefs.getInt("rule_revision:"+role,0)!=revision)invalid.add(role)
        }
        // Invalidate only this role, including terminal NO_MATCH from previous builds.
        val geometryRevision=2
        if(prefs.getInt("geometry_rule_revision",0)!=geometryRevision)
            invalid.add(NativeRendererGeometry.ROUTE)
        // Refresh a historical failed FeedDraw result once so the new logs
        // distinguish a real scan miss from a reused negative cache entry.
        val feedAdEvidenceRevision=1
        if(prefs.getInt("feed_ad_evidence_revision",0)!=feedAdEvidenceRevision &&
            prefs.getString("outcome:feed-ad",null)==DexRoleCache.Outcome.NO_MATCH.name)
            invalid.add("feed-ad")
        fun validate(names:Collection<String>)=names.sorted().flatMap { NativeDoubleTapContract.resolveDiscovered(loader,it) }.distinct()
        fun values(role:String):Set<String> = if(role in completed)prefs.getStringSet(DexRoleCache.storageKey(role),emptySet()).orEmpty() else emptySet()
        fun encoded(role:String):String?=if(role in completed)prefs.getString(DexRoleCache.storageKey(role),null) else null
        fun <T:Any> cached(raw:String?,role:String,decode:(String)->T?,validate:(T)->Boolean):T? {
            val result=raw?.let(decode)?.takeIf(validate)
            if((raw!=null && result==null) || (raw==null && prefs.getString("outcome:"+role,null)==DexRoleCache.Outcome.MATCHED.name))invalid.add(role)
            return result
        }
        val ownersCached=values("gesture")
        var verified=validate(ownersCached)
        if(verified.map { it.declaringClass.name }.toSet()!=ownersCached)invalid.add("gesture")
        val popupCached=encoded("popup")
        var popup=cached(popupCached,"popup",DexSignatureIndex.Popup::decode) { DanmakuMenuCleaner.validate(loader,it) }
        val qualityCached=encoded("selector")
        var quality=cached(qualityCached,"selector",DexSignatureIndex.QualitySelector::decode) { NativePlaybackQuality.validate(loader,it) }
        val controllerCached=encoded("controller")
        var controller=controllerCached?.let(DexSignatureIndex.QualityController::decode)?.takeIf { c->
            quality?.let { NativePlaybackQuality.validateController(loader,c,it) }==true
        }
        if(controllerCached!=null && controller==null)invalid.add("controller")
        val preparedCached=values("prepared")
        var prepared=preparedCached.sorted().filter { NativePlaybackQuality.validatePrepared(loader,it) }
        if(prepared.size!=preparedCached.size)invalid.add("prepared")
        var menu=encoded("menu-layout")?.split("|")
        if("menu-layout" in completed && (menuOwner==null || prefs.getString("menu_owner",null)!=menuOwner ||
            (menu!=null && !MoreMenuContract.acceptOrder(loader,menu))))invalid.add("menu-layout")
        // Publishing into the process registry is irreversible. A stale menu
        // contract must not claim the slot before its replacement is scanned.
        val menuEntryCached=encoded("menu-entry").takeUnless { "menu-entry" in invalid }
        var menuEntry=menuEntryCached?.let(MoreMenuEntryRoles.Match::decode)?.takeIf {
            menuOwner!=null && prefs.getString("menu_owner",null)==menuOwner && NativeVideoMenuEntry.accept(loader,it)
        }
        if("menu-entry" in completed && (menuOwner==null || prefs.getString("menu_owner",null)!=menuOwner ||
            (menuEntryCached!=null && menuEntry==null)))invalid.add("menu-entry")
        val liveCached=values("live-feed")
        var live=liveCached.mapNotNull(LiveFeedRoutes.Match::decode).filter { LiveFeedCleaner.resolve(loader,it)!=null }
        if(live.size!=liveCached.size || LiveFeedRoutes.unique(live).size!=live.size)invalid.add("live-feed")
        val liveRawCached=encoded("live-raw")
        var liveRaw=cached(liveRawCached,"live-raw",LiveFeedRoutes.Match::decode) { LiveFeedCleaner.resolveRaw(loader,it)!=null }
        var homeSections=cached(encoded(HomeDrawerGame.ROUTE),HomeDrawerGame.ROUTE,{ it.takeIf(String::isNotBlank) }) { HomeDrawerGame.accept(loader,it) }
        val sidebarCached=encoded("sidebar")
        var sidebar=cached(sidebarCached,"sidebar",SidebarModelContract.Match::decode) { SidebarModelContract.accept(loader,it) }
        val shortcutsCached=encoded("mine-shortcuts")
        var shortcuts=cached(shortcutsCached,"mine-shortcuts",MineShortcutRoles.Match::decode) { MineShortcutCleaner.accept(loader,it) }
        val mainDrawerCached=encoded("main-drawer")
        var mainDrawer=cached(mainDrawerCached,"main-drawer",MainDrawerContract.Match::decode) { MainDrawerContract.accept(loader,it) }
        val feedContinuityCached=encoded("feed-continuity")
        var feedContinuity=cached(feedContinuityCached,"feed-continuity",FeedContinuityContract.Match::decode) { FeedContinuityContract.accept(loader,it) }
        val hotspotsCached=encoded("same-product-hotspots")
        var hotspots=cached(hotspotsCached,"same-product-hotspots",SameProductHotspots.Match::decode) { SameProductHotspots.accept(loader,it) }
        val extraOutputCached=encoded("extra-surface-output")
        var extraOutput=cached(extraOutputCached,"extra-surface-output",ExtraSurfaceMiniBackend.OutputRole::decode) { ExtraSurfaceMiniBackend.accept(loader,it) }
        val feedAdCached=encoded("feed-ad")
        var feedAd=cached(feedAdCached,"feed-ad",FeedAdCleaner.Match::decode) { FeedAdCleaner.accept(loader,it) }
        val promoRoute=BottomCommercePromoContract.ROUTE
        var bottomPromo=cached(encoded(promoRoute),promoRoute,BottomCommercePromoContract.Match::decode) {
            BottomCommercePromoCleaner.accept(loader,it)
        }
        val couponRoute=BottomCommercePromoContract.COUPON_ROUTE
        var bottomCoupon=cached(encoded(couponRoute),couponRoute,BottomCommercePromoContract.Match::decode) {
            BottomCommercePromoCleaner.accept(loader,it,couponOnly=true)
        }
        val nativeBubbleRoute=BottomCommercePromoContract.NATIVE_RENDER_ROUTE
        val kmpBubbleRoute=BottomCommercePromoContract.KMP_RENDER_ROUTE
        var nativeBubble=cached(encoded(nativeBubbleRoute),nativeBubbleRoute,BottomCommercePromoContract.Match::decode) {
            BottomCommercePromoCleaner.acceptPresentation(loader,it,false)
        }
        var kmpBubble=cached(encoded(kmpBubbleRoute),kmpBubbleRoute,BottomCommercePromoContract.Match::decode) {
            BottomCommercePromoCleaner.acceptPresentation(loader,it,true)
        }
        val pendantRoute=DynamicPromoPolicy.COUPON_ROUTE
        val carouselRoute=DynamicPromoPolicy.MINE_ROUTE
        var pendantCoupon=cached(encoded(pendantRoute),pendantRoute,DynamicPromoPolicy.Coupon::decode) { DynamicPromoCleaner.acceptCoupon(loader,it) }
        var mineCarousel=cached(encoded(carouselRoute),carouselRoute,DynamicPromoPolicy.Carousel::decode) { DynamicPromoCleaner.acceptMine(loader,it) }
        val pauseAdCached=encoded("pause-ad-request")
        var pauseAd=cached(pauseAdCached,"pause-ad-request",PauseAdRequestContract.Match::decode) { PauseAdRequestContract.accept(loader,it) }
        val settingsRowsRevision=4
        val staleSettingsRows=prefs.getInt("official_settings_rows_revision",0)!=settingsRowsRevision
        if(staleSettingsRows && NativeSettingsRows.ROUTE in completed)invalid.add(NativeSettingsRows.ROUTE)
        var settingsRows=cached(encoded(NativeSettingsRows.ROUTE).takeUnless { staleSettingsRows },NativeSettingsRows.ROUTE,NativeSettingsRows.Match::decode) { NativeSettingsRows.accept(loader,it) }
        val feedRefreshCached=encoded(NativeFeedRefresh.ROUTE)
        var feedRefresh=cached(feedRefreshCached,NativeFeedRefresh.ROUTE,NativeFeedRefresh.Match::decode) { NativeFeedRefresh.accept(loader,it) }
        val nativeTabCached=encoded(NativeTabSwitchContract.ROUTE)
        var nativeTab=cached(nativeTabCached,NativeTabSwitchContract.ROUTE,NativeTabSwitchContract.Match::decode) { NativeTabSwitchContract.accept(loader,it) }
        val timelineCached=encoded(NativeTimelineContract.ROUTE)
        var timeline=cached(timelineCached,NativeTimelineContract.ROUTE,NativeTimelineContract.Match::decode) { NativeTimelineContract.accept(loader,it) }
        val oledCached=encoded(NativeOledActions.ROUTE)
        var oled=cached(oledCached,NativeOledActions.ROUTE,NativeOledActions.Match::decode) { NativeOledActions.accept(loader,it) }
        val episodeQueueCached=encoded(NativeEpisodeQueue.ROUTE)
        var episodeQueue=cached(episodeQueueCached,NativeEpisodeQueue.ROUTE,NativeEpisodeQueue.Match::decode) { NativeEpisodeQueue.accept(loader,it) }
        val swipeCached=encoded("swipe-release")
        var swipe=cached(swipeCached,"swipe-release",SwipeReleaseRoles.Match::decode) { NativeSwipeReleaseContract.accept(loader,it) }
        val oldGeometryRole=prefs.getInt("swipe_geometry_role_revision",0)!=1
        if(oldGeometryRole && "swipe-geometry" in completed)invalid.add("swipe-geometry")
        val geometryCached=encoded("swipe-geometry").takeUnless { oldGeometryRole }
        var geometry=cached(geometryCached,"swipe-geometry",SwipeGeometryRoles.Match::decode) { NativeSwipeGeometryContract.accept(loader,it) }
        val bindingCached=encoded("model-binding")
        var binding=bindingCached?.let(NativeModelBinding.Match::decode)
            ?.takeIf { NativeModelBinding.accept(loader,it) }
        if("model-binding" in completed && (hostOwner==null ||
            prefs.getString("binding_owner",null)!=hostOwner || (bindingCached!=null && binding==null)))
            invalid.add("model-binding")
        val oldPageRole=prefs.getInt("series_page_role_revision",0)!=1
        if(oldPageRole && "series-page" in completed)invalid.add("series-page")
        val pageCached=encoded("series-page").takeUnless { oldPageRole }
        var seriesPage=cached(pageCached,"series-page",SeriesPageRoles.Match::decode) { NativeSeriesPageContract.accept(loader,it) }
        val entryCached=encoded("native-entry")
        var nativeEntry=cached(entryCached,"native-entry",NativeEntryRoles.Match::decode) { NativeEntryContract.accept(loader,it) }
        val exitCached=encoded("series-exit")
        var seriesExit=cached(exitCached,"series-exit",SeriesExitRoles.Match::decode) { NativeSeriesExitContract.accept(loader,it) }
        val renderCached=encoded("render-attach")
        var renderAttach=renderCached?.let(NativeRenderAttachContract.Match::decode)?.takeIf { NativeRenderAttachContract.accept(loader,it) }
        if("render-attach" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner || (renderCached!=null && renderAttach==null)))invalid.add("render-attach")
        var renderGeometry=cached(encoded(NativeRendererGeometry.ROUTE),NativeRendererGeometry.ROUTE,
            NativeRendererGeometry.Match::decode) { NativeRendererGeometry.accept(loader,it) }
        val modesCached=encoded("renderer-modes")
        var rendererModes=modesCached?.let(NativeRendererModes.Match::decode)?.takeIf {
            hostOwner!=null && prefs.getString("binding_owner",null)==hostOwner && NativeRendererModes.accept(loader,it)
        }
        if("renderer-modes" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner ||
            (modesCached!=null && rendererModes==null)))invalid.add("renderer-modes")
        val surfaceCached=encoded("surface-flag")
        var surfaceFlag=surfaceCached?.let(SurfaceFlagRoles.Match::decode)?.takeIf { NativeSurfaceFlagContract.accept(loader,it) }
        if("surface-flag" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner || (surfaceCached!=null && surfaceFlag==null)))invalid.add("surface-flag")
        val radioCached=encoded("radio-mode")
        var radio=radioCached?.let(NativeRadioModeContract.Match::decode)?.takeIf {
            hostOwner!=null && prefs.getString("binding_owner",null)==hostOwner && NativeRadioModeContract.accept(loader,it)
        }
        if("radio-mode" in completed && (hostOwner==null || prefs.getString("binding_owner",null)!=hostOwner ||
            (radioCached!=null && radio==null)))invalid.add("radio-mode")
        val videoShopReadCached=encoded(VideoShopEngineRead.ROUTE)
        var videoShopRead=cached(videoShopReadCached,VideoShopEngineRead.ROUTE,VideoShopEngineRead.Match::decode) { VideoShopEngineRead.accept(loader,it) }
        val downloadCached=encoded(NativeDownloadConfig.ROUTE)
        var downloadConfig=cached(downloadCached,NativeDownloadConfig.ROUTE,NativeDownloadConfig.Match::decode) { NativeDownloadConfig.accept(loader,it) }
        var landscapeCapability=cached(encoded(NativeLandscapeCapability.ROUTE),NativeLandscapeCapability.ROUTE,NativeLandscapeCapability.Match::decode) { NativeLandscapeCapability.accept(loader,it) }
        var tabFactory=cached(encoded(NativeBottomTabFactory.ROUTE),NativeBottomTabFactory.ROUTE,NativeBottomTabFactory.Match::decode) { NativeBottomTabFactory.accept(loader,it) }
        var mineBadgeDot=cached(encoded(NativeMineBadgePorts.Kind.DOT.route),NativeMineBadgePorts.Kind.DOT.route,NativeMineBadgePorts.Match::decode) { it.kind==NativeMineBadgePorts.Kind.DOT && NativeMineBadgePorts.accept(loader,it) }
        var mineBadgeText=cached(encoded(NativeMineBadgePorts.Kind.TEXT.route),NativeMineBadgePorts.Kind.TEXT.route,NativeMineBadgePorts.Match::decode) { it.kind==NativeMineBadgePorts.Kind.TEXT && NativeMineBadgePorts.accept(loader,it) }
        var mineBadgeGate=cached(encoded(NativeMineBadgePorts.Kind.GATE.route),NativeMineBadgePorts.Kind.GATE.route,NativeMineBadgePorts.Match::decode) { it.kind==NativeMineBadgePorts.Kind.GATE && NativeMineBadgePorts.accept(loader,it) }
        var mineBadgeSidebar=cached(encoded(NativeMineBadgePorts.Kind.SIDEBAR.route),NativeMineBadgePorts.Kind.SIDEBAR.route,NativeMineBadgePorts.Match::decode) { it.kind==NativeMineBadgePorts.Kind.SIDEBAR && NativeMineBadgePorts.accept(loader,it) }
        var homeResponse=cached(encoded(NativeHomePagerFilter.RESPONSE_ROUTE),NativeHomePagerFilter.RESPONSE_ROUTE,NativeHomePagerFilter.ResponseMatch::decode) { NativeHomePagerFilter.acceptResponse(loader,it) }
        var downloadSelection=cached(encoded(NativeDownloadQuality.SELECTION_ROUTE),NativeDownloadQuality.SELECTION_ROUTE,NativeDownloadQuality.SelectionMatch::decode) { NativeDownloadQuality.acceptSelection(loader,it) }
        var mineBadge=cached(encoded(NativeMineBadgeAction.ROUTE),NativeMineBadgeAction.ROUTE,NativeMineBadgeAction.Match::decode) { NativeMineBadgeAction.accept(loader,it) }
        var landscapeComment=cached(encoded(NativeLandscapeCommentAction.ROUTE),NativeLandscapeCommentAction.ROUTE,NativeLandscapeCommentAction.Match::decode) { NativeLandscapeCommentAction.accept(loader,it) }
        var commentAction=cached(encoded(NativeCommentAction.ROUTE),NativeCommentAction.ROUTE,NativeCommentAction.Match::decode) { NativeCommentAction.accept(loader,it) }
        var composeCatalog=cached(encoded(NativeComposeCatalog.ROUTE),NativeComposeCatalog.ROUTE,NativeComposeCatalog.Match::decode) { NativeComposeCatalog.accept(loader,it) }
        var catalogEpisode=cached(encoded(NativeCatalogEpisode.ROUTE),NativeCatalogEpisode.ROUTE,NativeCatalogEpisode.Match::decode) {
            composeCatalog?.let { model->NativeCatalogEpisode.accept(loader,it,model) }==true
        }
        var pauseIcon=cached(encoded(NativePauseIcon.ROUTE),NativePauseIcon.ROUTE,{ it.toIntOrNull() }) { NativePauseIcon.accept(ctx,it) }
        var textCatalogFrame=cached(encoded(NativeTextCatalogEpisode.FRAME),NativeTextCatalogEpisode.FRAME,NativeTextCatalogEpisode.Match::decode) { NativeTextCatalogEpisode.accept(loader,it,false) }
        var textCatalogHandler=cached(encoded(NativeTextCatalogEpisode.HANDLER),NativeTextCatalogEpisode.HANDLER,NativeTextCatalogEpisode.Match::decode) { NativeTextCatalogEpisode.accept(loader,it,true) }
        val catalogueRoles=setOf(NativeComposeCatalog.ROUTE,NativeCatalogEpisode.ROUTE)
        if(catalogueRoles.any { it !in completed || it in invalid })invalid.addAll(catalogueRoles)
        val reused=DexRoleCache.reusable(completed,invalid)
        val requested=DexRoleCache.requested(reused,menuOwner!=null,hostOwner!=null)
        if(requested.isEmpty() && !needsAdScan)return Result(verified,popup,quality,controller,prepared,live+listOfNotNull(liveRaw),
            "DEX role cache hit; revalidated="+reused.size,menuOwner==null || hostOwner==null)
        val done=reused.toMutableSet()
        val base=NativeDoubleTapContract.gestureBase(loader)?.name
        fun <T:Any> rolePool(role:String,name:String,extract:(DexSignatureIndex.Inventory)->Iterable<T>)=
            DexCandidatePool(role,DexRoleCache.candidateLimit(role,name),extract)
        val owners=rolePool("gesture","owners") { inventory->
            inventory.gestures.filter { NativeDoubleTapContract.matchesShape(it,base) }.map { it.name }
        }
        val popups=rolePool("popup","popups") { it.popups }
        val qualities=rolePool("selector","qualities") { it.selectors }
        val controllers=rolePool("controller","controllers") { it.controllers }
        val preparedOwners=rolePool("prepared","preparedOwners") { it.prepared }
        val menuLayouts=rolePool("menu-layout","menuLayouts") { listOf(it.menuFields).filter { fields->fields.isNotEmpty() } }
        val menuEntries=rolePool("menu-entry","menuEntries") { it.moreMenuEntries }
        val menuImages=rolePool("menu-entry","menuImages") { it.moreMenuImages }
        val liveRoutes=rolePool("live-feed","liveRoutes") { it.liveRoutes }
        val rawConverters=rolePool("live-raw","rawConverters") { it.liveRawConverters }
        val homeSectionPool=rolePool(HomeDrawerGame.ROUTE,"homeDrawerSections") { it.homeDrawerSections }
        val sidebarModels=rolePool("sidebar","sidebarModels") { it.sidebarModels }
        val mineShortcuts=rolePool("mine-shortcuts","mineShortcuts") { it.mineShortcuts }
        val mainDrawers=rolePool("main-drawer","mainDrawers") { it.mainDrawers }
        val feedContinuityRoutes=rolePool("feed-continuity","feedContinuityRoutes") { it.feedContinuity }
        val hotspotRoutes=rolePool("same-product-hotspots","hotspotRoutes") { it.sameProductHotspots }
        val extraOutputs=rolePool("extra-surface-output","extraOutputs") { it.extraSurfaceOutputs }
        val extraSdk=rolePool("extra-surface-output","extraSdk") { it.extraSurfaceSdk }
        val feedAds=rolePool("feed-ad","feedAds") { it.feedAdQueues }
        val bottomPromos=rolePool(promoRoute,"bottomCommercePromos") { it.bottomCommercePromos }
        val bottomCoupons=rolePool(couponRoute,"bottomCommerceCoupons") { it.bottomCommerceCoupons }
        val nativeBubbles=rolePool(nativeBubbleRoute,"bottomCommerceNativeRender") { it.bottomCommerceNativeRender }
        val kmpBubbles=rolePool(kmpBubbleRoute,"bottomCommerceKmpRender") { it.bottomCommerceKmpRender }
        val pendantCoupons=rolePool(pendantRoute,"pendantCoupons") { it.pendantCouponTips }
        val mineCarousels=rolePool(carouselRoute,"mineCarousels") { it.mineActivityCarousels }
        val pauseAds=rolePool("pause-ad-request","pauseAds") { it.pauseAdRequests }
        val settingsRowsPool=rolePool(NativeSettingsRows.ROUTE,"settingsRows") { it.nativeSettingsRows }
        val feedRefreshGates=rolePool(NativeFeedRefresh.ROUTE,"feedRefreshGates") { it.nativeFeedRefresh }
        val nativeTabSwitches=rolePool(NativeTabSwitchContract.ROUTE,"nativeTabSwitches") { it.nativeTabSwitches }
        val nativeTimelines=rolePool(NativeTimelineContract.ROUTE,"nativeTimelines") { it.nativeTimelines }
        val nativeOled=rolePool(NativeOledActions.ROUTE,"nativeOled") { it.nativeOledActions }
        val episodeQueues=rolePool(NativeEpisodeQueue.ROUTE,"episodeQueues") { it.nativeEpisodeQueues }
        val videoShopReads=rolePool(VideoShopEngineRead.ROUTE,"videoShopReads") { it.videoShopEngineReads }
        val downloads=rolePool(NativeDownloadConfig.ROUTE,"downloads") { it.downloadConfigs }
        val modelBindings=rolePool("model-binding","modelBindings") { it.modelBindings }
        val swipeResets=rolePool("swipe-release","swipeResets") { it.swipeEvidence.resets }
        val swipeSwitches=rolePool("swipe-release","swipeSwitches") { it.swipeEvidence.switches }
        val swipeGeometry=rolePool("swipe-geometry","swipeGeometry") { it.swipeGeometry }
        val pageActivities=rolePool("series-page","pageActivities") { it.seriesPageEvidence.activities }
        val pagePresenters=rolePool("series-page","pagePresenters") { it.seriesPageEvidence.presenters }
        val pageListeners=rolePool("series-page-listener","pageListeners") { it.seriesPageEvidence.listeners }
        val entryRoles=rolePool("native-entry","entryRoles") { it.nativeEntryEvidence.entries }
        val entryAdapters=rolePool("native-entry","entryAdapters") { it.nativeEntryEvidence.adapters }
        val exitTransfers=rolePool("series-exit","exitTransfers") { it.seriesExitEvidence.transfers }
        val exitManagers=rolePool("series-exit","exitManagers") { it.seriesExitEvidence.managers }
        val exitExtras=rolePool("series-exit","exitExtras") { it.seriesExitEvidence.extras }
        val renderAttaches=rolePool("render-attach","renderAttaches") { it.renderAttach }
        val renderGeometryPool=rolePool(NativeRendererGeometry.ROUTE,"renderGeometry") { it.rendererGeometry }
        val renderModes=rolePool("renderer-modes","renderModes") { it.rendererModes }
        val surfaceFlags=rolePool("surface-flag","surfaceFlags") { it.surfaceFlags }
        val radioModes=rolePool("radio-mode","radioModes") { it.radioModes }
        val landscapeCapabilities=rolePool(NativeLandscapeCapability.ROUTE,"landscapeCapabilities") { it.landscapeCapabilities }
        val tabFactories=rolePool(NativeBottomTabFactory.ROUTE,"bottomTabFactories") { it.bottomTabFactories }
        val mineBadgeDotPool=rolePool(NativeMineBadgePorts.Kind.DOT.route,"mineBadgeDot") { it.mineBadgeDot }
        val mineBadgeTextPool=rolePool(NativeMineBadgePorts.Kind.TEXT.route,"mineBadgeText") { it.mineBadgeText }
        val mineBadgeGatePool=rolePool(NativeMineBadgePorts.Kind.GATE.route,"mineBadgeGate") { it.mineBadgeGate }
        val mineBadgeSidebarPool=rolePool(NativeMineBadgePorts.Kind.SIDEBAR.route,"mineBadgeSidebar") { it.mineBadgeSidebar }
        val homePagerResponses=rolePool(NativeHomePagerFilter.RESPONSE_ROUTE,"homePagerResponses") { it.homePagerResponses }
        val downloadSelections=rolePool(NativeDownloadQuality.SELECTION_ROUTE,"downloadSelections") { it.downloadSelections }
        val mineBadgeActions=rolePool(NativeMineBadgeAction.ROUTE,"mineBadgeActions") { it.mineBadgeActions }
        val landscapeComments=rolePool(NativeLandscapeCommentAction.ROUTE,"landscapeCommentActions") { it.landscapeCommentActions }
        val commentActions=rolePool(NativeCommentAction.ROUTE,"commentActions") { it.commentActions }
        val composeCatalogs=rolePool(NativeComposeCatalog.ROUTE,"composeCatalogs") { it.composeCatalogs }
        val catalogEpisodes=rolePool(NativeCatalogEpisode.ROUTE,"catalogEpisodes") { it.nativeCatalogEpisodes }
        val textCatalogFrames=rolePool(NativeTextCatalogEpisode.FRAME,"textCatalogFrames") { it.textCatalogFrames }
        val textCatalogHandlers=rolePool(NativeTextCatalogEpisode.HANDLER,"textCatalogHandlers") { it.textCatalogHandlers }
        val pauseIcons=rolePool(NativePauseIcon.ROUTE,"pauseIcons") { it.pauseIcons }
        val pools:List<DexCandidatePool<*>> = listOf(owners,popups,qualities,controllers,preparedOwners,
            menuLayouts,liveRoutes,homeSectionPool,sidebarModels,modelBindings,swipeResets,swipeSwitches,swipeGeometry,pageActivities,pagePresenters,entryRoles,entryAdapters,
            exitTransfers,exitManagers,exitExtras,renderAttaches,renderModes,renderGeometryPool,surfaceFlags,radioModes,mineShortcuts,mainDrawers,
            feedContinuityRoutes,rawConverters,menuEntries,menuImages,hotspotRoutes,extraOutputs,extraSdk,feedAds,pauseAds,bottomPromos,bottomCoupons,nativeBubbles,kmpBubbles,pendantCoupons,mineCarousels,
            settingsRowsPool,feedRefreshGates,videoShopReads,downloads,nativeTabSwitches,nativeTimelines,nativeOled,episodeQueues,pauseIcons,composeCatalogs,catalogEpisodes,textCatalogFrames,textCatalogHandlers,commentActions,mineBadgeDotPool,mineBadgeTextPool,mineBadgeGatePool,mineBadgeSidebarPool,mineBadgeActions,tabFactories,landscapeCapabilities,landscapeComments,homePagerResponses,downloadSelections)
        val failed=linkedSetOf<String>()
        val roleNanos=linkedMapOf<String,Long>()
        val scanStarted=SystemClock.uptimeMillis()
        runCatching {
            for((path,group) in entries.groupBy { it.path })ZipFile(File(path)).use { zip->
                for(record in group) {
                    val active=requested-failed
                    if(active.isEmpty() && !needsAdScan)break
                    val entry=zip.getEntry(record.name) ?: error("DEX changed")
                    require(entry.size==record.size && entry.crc==record.crc)
                    val data=zip.getInputStream(entry).use { stream->
                        val bytes=ByteArray(record.size.toInt())
                        var n=0
                        while(n<bytes.size) { val read=stream.read(bytes,n,bytes.size-n);require(read>0);n+=read }
                        require(stream.read()==-1);bytes
                    }
                    if(needsAdScan) {
                        adScanned++
                        runCatching { DexSignatureIndex.feedPorts(data) }.onSuccess { feedPorts.addAll(it) }
                            .onFailure { feedFailed=true;LogUtil.warn("信息流补载合同扫描失败 "+it.javaClass.simpleName) }
                        runCatching { DexSignatureIndex.promotionStates(data) }
                            .onSuccess { promoOwners.addAll(it) }.onFailure { promoFailed=true }
                        runCatching { DexSignatureIndex.implementationsOf(
                            data,"Lcom/dragon/read/ad/manager/NsAdConfigManagerApi;") }
                            .onSuccess { discoveredAdOwners.addAll(it) }
                            .onFailure { adScanFailed=true;LogUtil.warn("广告 DEX 解析失败: "+record.name+" "+it.javaClass.simpleName) }
                    }
                    if(active.isEmpty())continue
                    val inventory=runCatching { DexSignatureIndex.inventory(data,menuOwner,active,hostOwner) }.getOrNull()
                    if(inventory==null) { failed.addAll(active);continue }
                    inventory.roleNanos.forEach { (role,nanos)->roleNanos[role]=(roleNanos[role] ?: 0L)+nanos }
                    failed.addAll(inventory.failed)
                    for(pool in pools)if(pool.id in active)pool.collect(inventory,failed)
                    if("series-page" in active) {
                        if(!inventory.seriesPageEvidence.listenersComplete)failed.add(pageListeners.id)
                        pageListeners.collect(inventory,failed)
                    }
                }
            }
        }.onFailure { adScanFailed=true;failed.addAll(requested);LogUtil.warn("DEX inventory failed "+it.javaClass.simpleName) }
        if(needsAdScan && !promoFailed && !adScanFailed && adScanned==entries.size)
            PromotionRoutes.commentOwner=promoOwners.singleOrNull()
        if(needsAdScan && !feedFailed && !adScanFailed && adScanned==entries.size)
            FeedDelivery.ports=feedPorts.toSet()
        val adOwners=if(needsAdScan)discoveredAdOwners else savedAdOwners
        if(needsAdScan && !feedFailed && !promoFailed && !adScanFailed && adScanned==entries.size)cache(ctx).edit()
            .putString("ad-implementation-fingerprint",id)
            .putInt("ad-implementation-schema",4)
            .putStringSet("feed-delivery",FeedDelivery.ports)
            .putString("ad-comment-owner",PromotionRoutes.commentOwner)
            .putInt("ad-implementation-dex-count",entries.size)
            .putStringSet("ad-implementation-owners",adOwners.toSet()).apply()
        NativeAdCleaner.discoveredOwners=adOwners.toSet()
        FeatureTrace.route("ad-implementation-dex",if(adOwners.isEmpty())Stage.MISSING else Stage.MATCHED,
            "source="+(if(needsAdScan)"SCAN" else "CACHE")+" count="+adOwners.size+
            " scanned="+adScanned+"/"+entries.size+" parseFailed="+adScanFailed)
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
        fun <T:Any> resolveUnique(role:String,pool:DexCandidatePool<T>,validate:(T)->Boolean):T? {
            val match=pool.unique(failed,validate)
            complete(role,pool.size()!=1 || match!=null,pool.size(),match!=null)
            if(match==null && pool.size()>0) {
                LogUtil.info("DEX role evidence: role="+role+" outcome="+outcomes[role]+
                    " candidates="+pool.diagnosticCandidates())
            }
            return match
        }
        if("gesture" in requested) {
            verified=if("gesture" in failed)emptyList() else validate(owners.values())
            complete("gesture",base!=null && verified.map { it.declaringClass.name }.distinct().size==owners.size(),if(owners.size()==0)0 else 1,verified.isNotEmpty())
        }
        if("popup" in requested) {
            popup=resolveUnique("popup",popups) { DanmakuMenuCleaner.validate(loader,it) }
        }
        if("selector" in requested) {
            quality=resolveUnique("selector",qualities) { NativePlaybackQuality.validate(loader,it) }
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
            menu=resolveUnique("menu-layout",menuLayouts) { MoreMenuContract.acceptOrder(loader,it) }
            FeatureTrace.route("video-menu-cleaner",if(menu!=null)Stage.MATCHED else Stage.MISSING,"constructor field order DEX")
        }
        if("menu-entry" in requested) {
            val candidates=if("menu-entry" in failed)emptyList() else MoreMenuEntryRoles.join(menuEntries.values(),menuImages.values())
            val validated=candidates.distinct().filter { NativeVideoMenuEntry.accept(loader,it) }
            menuEntry=validated.singleOrNull()
            complete("menu-entry",menuEntry!=null || validated.isEmpty(),candidates.size,menuEntry!=null)
            FeatureTrace.route("video-menu-settings",if(menuEntry!=null)Stage.MATCHED else Stage.MISSING,"native external action and bitmap roles: candidates="+candidates.size+" validated="+validated.size+" officialExternalDefault="+(menuEntry?.model?.verifiedNullExtra==true))
        }
        if("live-feed" in requested) {
            val unique=LiveFeedRoutes.unique(liveRoutes.values())
            live=if("live-feed" in failed)emptyList() else unique.filter { LiveFeedCleaner.resolve(loader,it)!=null }
            complete("live-feed",live.size==unique.size,
                if(liveRoutes.size()==0)0 else if(unique.isEmpty())2 else 1,live.isNotEmpty())
        }
        if("live-raw" in requested) {
            liveRaw=resolveUnique("live-raw",rawConverters) { LiveFeedCleaner.resolveRaw(loader,it)!=null }
            FeatureTrace.route("liveRawData",if(liveRaw!=null)Stage.MATCHED else Stage.MISSING,"raw model conversion roles")
        }
        if(HomeDrawerGame.ROUTE in requested) {
            homeSections=resolveUnique(HomeDrawerGame.ROUTE,homeSectionPool) { HomeDrawerGame.accept(loader,it) }
            FeatureTrace.route(HomeDrawerGame.ROUTE,if(homeSections!=null)Stage.MATCHED else Stage.MISSING,"home sidebar enum dispatch")
        }
        if("sidebar" in requested) {
            sidebar=resolveUnique("sidebar",sidebarModels) { SidebarModelContract.accept(loader,it) }
            FeatureTrace.route("mine-native-drawer",if(sidebar!=null)Stage.MATCHED else Stage.MISSING,"serializer field roles DEX")
        }
        if("mine-shortcuts" in requested) {
            shortcuts=resolveUnique("mine-shortcuts",mineShortcuts) { MineShortcutCleaner.accept(loader,it) }
            FeatureTrace.route("mine-native-shortcuts",if(shortcuts!=null)Stage.MATCHED else Stage.MISSING,"DEX presentation and dispatch roles")
        }
        if("main-drawer" in requested) {
            mainDrawer=resolveUnique("main-drawer",mainDrawers) { MainDrawerContract.accept(loader,it) }
        }
        if("feed-continuity" in requested) {
            feedContinuity=resolveUnique("feed-continuity",feedContinuityRoutes) { FeedContinuityContract.accept(loader,it) }
        }
        if("model-binding" in requested) {
            binding=resolveUnique("model-binding",modelBindings) { NativeModelBinding.accept(loader,it) }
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
            geometry=resolveUnique("swipe-geometry",swipeGeometry) { NativeSwipeGeometryContract.accept(loader,it) }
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
            renderAttach=resolveUnique("render-attach",renderAttaches) { NativeRenderAttachContract.accept(loader,it) }
            FeatureTrace.route("unified-native-host-normal-attach",if(renderAttach!=null)Stage.MATCHED else Stage.MISSING,"shared factory and mode roles DEX")
        }
        if(NativeRendererGeometry.ROUTE in requested) {
            renderGeometry=resolveUnique(NativeRendererGeometry.ROUTE,renderGeometryPool) { NativeRendererGeometry.accept(loader,it) }
        }
        if("renderer-modes" in requested) {
            rendererModes=resolveUnique("renderer-modes",renderModes) { NativeRendererModes.accept(loader,it) }
        }
        if("surface-flag" in requested) {
            val candidates=surfaceFlags.values().filter { NativeSurfaceFlagContract.correspondsToExit(loader,it) }
            surfaceFlag=if("surface-flag" in failed)null else candidates.singleOrNull()?.takeIf { NativeSurfaceFlagContract.accept(loader,it) }
            val dependencyReady="series-exit" in done
            complete("surface-flag",dependencyReady && (candidates.size!=1 || surfaceFlag!=null),candidates.size,surfaceFlag!=null)
            FeatureTrace.route("continuity-surface-contract",if(surfaceFlag!=null)Stage.MATCHED else Stage.MISSING,"native exit role and exact boolean propagation")
        }
        if("radio-mode" in requested) {
            radio=resolveUnique("radio-mode",radioModes) { NativeRadioModeContract.accept(loader,it) }
        }
        if("same-product-hotspots" in requested) {
            hotspots=resolveUnique("same-product-hotspots",hotspotRoutes) { SameProductHotspots.accept(loader,it) }
        }
        if("extra-surface-output" in requested) {
            extraOutput=if(extraSdk.size()==1)extraOutputs.unique(failed) { ExtraSurfaceMiniBackend.accept(loader,it) } else null
            complete("extra-surface-output",extraOutputs.size()!=1 || extraOutput!=null,extraOutputs.size(),extraOutput!=null)
        }
        if("feed-ad" in requested) {
            feedAd=resolveUnique("feed-ad",feedAds) { FeedAdCleaner.accept(loader,it) }
        }
        if(promoRoute in requested) {
            bottomPromo=resolveUnique(promoRoute,bottomPromos) { BottomCommercePromoCleaner.accept(loader,it) }
        }
        if(couponRoute in requested) {
            bottomCoupon=resolveUnique(couponRoute,bottomCoupons) { BottomCommercePromoCleaner.accept(loader,it,couponOnly=true) }
        }
        if(nativeBubbleRoute in requested)nativeBubble=resolveUnique(nativeBubbleRoute,nativeBubbles) { BottomCommercePromoCleaner.acceptPresentation(loader,it,false) }
        if(kmpBubbleRoute in requested)kmpBubble=resolveUnique(kmpBubbleRoute,kmpBubbles) { BottomCommercePromoCleaner.acceptPresentation(loader,it,true) }
        if(pendantRoute in requested)pendantCoupon=resolveUnique(pendantRoute,pendantCoupons) { DynamicPromoCleaner.acceptCoupon(loader,it) }
        if(carouselRoute in requested)mineCarousel=resolveUnique(carouselRoute,mineCarousels) { DynamicPromoCleaner.acceptMine(loader,it) }
        if("pause-ad-request" in requested) {
            pauseAd=resolveUnique("pause-ad-request",pauseAds) { PauseAdRequestContract.accept(loader,it) }
        }
        if(NativeSettingsRows.ROUTE in requested) {
            settingsRows=resolveUnique(NativeSettingsRows.ROUTE,settingsRowsPool) { NativeSettingsRows.accept(loader,it) }
        }
        if(NativeFeedRefresh.ROUTE in requested) {
            feedRefresh=resolveUnique(NativeFeedRefresh.ROUTE,feedRefreshGates) { NativeFeedRefresh.accept(loader,it) }
        }
        if(NativeTabSwitchContract.ROUTE in requested) {
            nativeTab=resolveUnique(NativeTabSwitchContract.ROUTE,nativeTabSwitches) { NativeTabSwitchContract.accept(loader,it) }
        }
        if(NativeTimelineContract.ROUTE in requested) {
            timeline=resolveUnique(NativeTimelineContract.ROUTE,nativeTimelines) { NativeTimelineContract.accept(loader,it) }
        }
        if(NativeOledActions.ROUTE in requested) {
            oled=resolveUnique(NativeOledActions.ROUTE,nativeOled) { NativeOledActions.accept(loader,it) }
        }
        if(NativeEpisodeQueue.ROUTE in requested) {
            episodeQueue=resolveUnique(NativeEpisodeQueue.ROUTE,episodeQueues) { NativeEpisodeQueue.accept(loader,it) }
        }
        if(VideoShopEngineRead.ROUTE in requested) {
            videoShopRead=resolveUnique(VideoShopEngineRead.ROUTE,videoShopReads) { VideoShopEngineRead.accept(loader,it) }
        }
        if(NativeDownloadConfig.ROUTE in requested) {
            downloadConfig=resolveUnique(NativeDownloadConfig.ROUTE,downloads) { NativeDownloadConfig.accept(loader,it) }
        }
        if(NativeLandscapeCapability.ROUTE in requested)landscapeCapability=resolveUnique(NativeLandscapeCapability.ROUTE,landscapeCapabilities) { NativeLandscapeCapability.accept(loader,it) }
        if(NativeBottomTabFactory.ROUTE in requested)tabFactory=resolveUnique(NativeBottomTabFactory.ROUTE,tabFactories) { NativeBottomTabFactory.accept(loader,it) }
        if(NativeMineBadgePorts.Kind.DOT.route in requested)mineBadgeDot=resolveUnique(NativeMineBadgePorts.Kind.DOT.route,mineBadgeDotPool) { NativeMineBadgePorts.accept(loader,it) }
        if(NativeMineBadgePorts.Kind.TEXT.route in requested)mineBadgeText=resolveUnique(NativeMineBadgePorts.Kind.TEXT.route,mineBadgeTextPool) { NativeMineBadgePorts.accept(loader,it) }
        if(NativeMineBadgePorts.Kind.GATE.route in requested)mineBadgeGate=resolveUnique(NativeMineBadgePorts.Kind.GATE.route,mineBadgeGatePool) { NativeMineBadgePorts.accept(loader,it) }
        if(NativeMineBadgePorts.Kind.SIDEBAR.route in requested)mineBadgeSidebar=resolveUnique(NativeMineBadgePorts.Kind.SIDEBAR.route,mineBadgeSidebarPool) { NativeMineBadgePorts.accept(loader,it) }
        if(NativeHomePagerFilter.RESPONSE_ROUTE in requested)homeResponse=resolveUnique(NativeHomePagerFilter.RESPONSE_ROUTE,homePagerResponses) { NativeHomePagerFilter.acceptResponse(loader,it) }
        if(NativeDownloadQuality.SELECTION_ROUTE in requested)downloadSelection=resolveUnique(NativeDownloadQuality.SELECTION_ROUTE,downloadSelections) { NativeDownloadQuality.acceptSelection(loader,it) }
        if(NativeMineBadgeAction.ROUTE in requested)mineBadge=resolveUnique(NativeMineBadgeAction.ROUTE,mineBadgeActions) { NativeMineBadgeAction.accept(loader,it) }
        if(NativeLandscapeCommentAction.ROUTE in requested)landscapeComment=resolveUnique(NativeLandscapeCommentAction.ROUTE,landscapeComments) { NativeLandscapeCommentAction.accept(loader,it) }
        if(NativeCommentAction.ROUTE in requested)commentAction=resolveUnique(NativeCommentAction.ROUTE,commentActions) { NativeCommentAction.accept(loader,it) }
        if(NativeComposeCatalog.ROUTE in requested) {
            // A stripped trace string is not a failure if the stable native
            // catalogue bind and content path independently prove the model.
            val anchors=catalogEpisodes.values().map { it.model }.toSet()
            val candidates=composeCatalogs.values().filter { it.model in anchors }
            val role=NativeComposeCatalog.ROUTE
            if(NativeCatalogEpisode.ROUTE in failed)failed.add(role)
            val match=if(role in failed)null else candidates.singleOrNull()
            composeCatalog=match?.takeIf { NativeComposeCatalog.accept(loader,it) }
            complete(role,candidates.size!=1 || composeCatalog!=null,candidates.size,composeCatalog!=null)
            LogUtil.info("DEX catalogue evidence: models="+anchors.size+" renderers="+candidates.size+
                " matched="+(composeCatalog!=null))
        }
        if(NativeTextCatalogEpisode.FRAME in requested)textCatalogFrame=resolveUnique(NativeTextCatalogEpisode.FRAME,textCatalogFrames) { NativeTextCatalogEpisode.accept(loader,it,false) }
        if(NativeTextCatalogEpisode.HANDLER in requested)textCatalogHandler=resolveUnique(NativeTextCatalogEpisode.HANDLER,textCatalogHandlers) { NativeTextCatalogEpisode.accept(loader,it,true) }
        if(NativeCatalogEpisode.ROUTE in requested)catalogEpisode=resolveUnique(NativeCatalogEpisode.ROUTE,catalogEpisodes) {
            composeCatalog?.let { model->NativeCatalogEpisode.accept(loader,it,model) }==true
        }
        if(NativePauseIcon.ROUTE in requested)pauseIcon=resolveUnique(NativePauseIcon.ROUTE,pauseIcons) { NativePauseIcon.accept(ctx,it) }
        val editor=prefs.edit()
        if(!same)editor.clear()
        editor.putInt("geometry_rule_revision",geometryRevision)
            .putInt("feed_ad_evidence_revision",feedAdEvidenceRevision)
        for((role,outcome) in outcomes) {
            editor.putString("outcome:"+role,outcome.name)
            roleRevisions[role]?.let { editor.putInt("rule_revision:"+role,it) }
        }
        editor.putString("fingerprint",id).putStringSet("complete_roles",done.toSet())
            .putStringSet(DexRoleCache.storageKey("gesture"),verified.map { it.declaringClass.name }.toSet())
            .putString(DexRoleCache.storageKey("popup"),popup?.encode()).putString(DexRoleCache.storageKey("selector"),quality?.encode())
            .putString(DexRoleCache.storageKey("controller"),controller?.encode()).putStringSet(DexRoleCache.storageKey("prepared"),prepared.toSet())
            .putString("menu_owner",menuOwner).putString(DexRoleCache.storageKey("menu-layout"),menu?.joinToString("|")).putString(DexRoleCache.storageKey("menu-entry"),menuEntry?.encode())
            .putStringSet(DexRoleCache.storageKey("live-feed"),live.map { it.encode() }.toSet()).putString(DexRoleCache.storageKey("live-raw"),liveRaw?.encode())
            .putString(DexRoleCache.storageKey(HomeDrawerGame.ROUTE),homeSections)
            .putString(DexRoleCache.storageKey("sidebar"),sidebar?.encode()).putString(DexRoleCache.storageKey("mine-shortcuts"),shortcuts?.encode())
            .putString(DexRoleCache.storageKey("main-drawer"),mainDrawer?.encode())
            .putString(DexRoleCache.storageKey("feed-continuity"),feedContinuity?.encode())
            .putString(DexRoleCache.storageKey("same-product-hotspots"),hotspots?.encode())
            .putString(DexRoleCache.storageKey("extra-surface-output"),extraOutput?.encode())
            .putString(DexRoleCache.storageKey("feed-ad"),feedAd?.encode())
            .putString(DexRoleCache.storageKey(promoRoute),bottomPromo?.encode())
            .putString(DexRoleCache.storageKey(couponRoute),bottomCoupon?.encode())
            .putString(DexRoleCache.storageKey(nativeBubbleRoute),nativeBubble?.encode())
            .putString(DexRoleCache.storageKey(kmpBubbleRoute),kmpBubble?.encode())
            .putString(DexRoleCache.storageKey(pendantRoute),pendantCoupon?.encode())
            .putString(DexRoleCache.storageKey(carouselRoute),mineCarousel?.encode())
            .putString(DexRoleCache.storageKey("pause-ad-request"),pauseAd?.encode())
            .putString(DexRoleCache.storageKey(NativePauseIcon.ROUTE),pauseIcon?.toString())
            .putString(DexRoleCache.storageKey(NativeComposeCatalog.ROUTE),composeCatalog?.encode())
            .putString(DexRoleCache.storageKey(NativeCatalogEpisode.ROUTE),catalogEpisode?.encode())
            .putString(DexRoleCache.storageKey(NativeTextCatalogEpisode.FRAME),textCatalogFrame?.encode())
            .putString(DexRoleCache.storageKey(NativeTextCatalogEpisode.HANDLER),textCatalogHandler?.encode())
            .putString(DexRoleCache.storageKey(NativeBottomTabFactory.ROUTE),tabFactory?.encode())
            .putString(DexRoleCache.storageKey(NativeLandscapeCapability.ROUTE),landscapeCapability?.encode())
            .putString(DexRoleCache.storageKey(NativeMineBadgePorts.Kind.DOT.route),mineBadgeDot?.encode())
            .putString(DexRoleCache.storageKey(NativeMineBadgePorts.Kind.TEXT.route),mineBadgeText?.encode())
            .putString(DexRoleCache.storageKey(NativeMineBadgePorts.Kind.GATE.route),mineBadgeGate?.encode())
            .putString(DexRoleCache.storageKey(NativeMineBadgePorts.Kind.SIDEBAR.route),mineBadgeSidebar?.encode())
            .putString(DexRoleCache.storageKey(NativeHomePagerFilter.RESPONSE_ROUTE),homeResponse?.encode())
            .putString(DexRoleCache.storageKey(NativeDownloadQuality.SELECTION_ROUTE),downloadSelection?.encode())
            .putString(DexRoleCache.storageKey(NativeMineBadgeAction.ROUTE),mineBadge?.encode())
            .putString(DexRoleCache.storageKey(NativeLandscapeCommentAction.ROUTE),landscapeComment?.encode())
            .putString(DexRoleCache.storageKey(NativeCommentAction.ROUTE),commentAction?.encode())
            .remove("native_settings_row")
            .putInt("official_settings_rows_revision",settingsRowsRevision)
            .putString(DexRoleCache.storageKey(NativeSettingsRows.ROUTE),settingsRows?.encode())
            .putString(DexRoleCache.storageKey(NativeFeedRefresh.ROUTE),feedRefresh?.encode())
            .putString(DexRoleCache.storageKey(NativeTabSwitchContract.ROUTE),nativeTab?.encode())
            .putString(DexRoleCache.storageKey(NativeTimelineContract.ROUTE),timeline?.encode())
            .putString(DexRoleCache.storageKey(NativeOledActions.ROUTE),oled?.encode())
            .putString(DexRoleCache.storageKey(NativeEpisodeQueue.ROUTE),episodeQueue?.encode())
            .putString(DexRoleCache.storageKey(VideoShopEngineRead.ROUTE),videoShopRead?.encode()).putString(DexRoleCache.storageKey(NativeDownloadConfig.ROUTE),downloadConfig?.encode())
            .putString("binding_owner",hostOwner).putString(DexRoleCache.storageKey("model-binding"),binding?.encode())
            .putString(DexRoleCache.storageKey("swipe-release"),swipe?.encode())
            .putInt("swipe_geometry_role_revision",1).putString(DexRoleCache.storageKey("swipe-geometry"),geometry?.encode())
            .putInt("series_page_role_revision",1)
            .putString(DexRoleCache.storageKey("series-page"),seriesPage?.encode()).putString(DexRoleCache.storageKey("native-entry"),nativeEntry?.encode())
            .putString(DexRoleCache.storageKey("series-exit"),seriesExit?.encode()).putString(DexRoleCache.storageKey("render-attach"),renderAttach?.encode())
            .putString(DexRoleCache.storageKey(NativeRendererGeometry.ROUTE),renderGeometry?.encode())
            .putString(DexRoleCache.storageKey("renderer-modes"),rendererModes?.encode()).putString(DexRoleCache.storageKey("surface-flag"),surfaceFlag?.encode())
            .putString(DexRoleCache.storageKey("radio-mode"),radio?.encode()).apply()
        for((role,outcome) in outcomes)FeatureTrace.route("dex-contract:"+role,
            when(outcome) {
                DexRoleCache.Outcome.MATCHED->Stage.MATCHED
                DexRoleCache.Outcome.ERROR->Stage.ERROR
                DexRoleCache.Outcome.AMBIGUOUS->Stage.BLOCKED
                DexRoleCache.Outcome.DEFERRED->Stage.DISCOVERY
                DexRoleCache.Outcome.NO_MATCH->Stage.MISSING
            },outcome.name)
        outcomes["feed-ad"]?.let {
            val fromCache="feed-ad" in reused
            FeedAdCleaner.reportDiscovery(it.name,if(fromCache)null else feedAds.size(),fromCache)
        }
        if(roleNanos.isNotEmpty())LogUtil.info("DEX roleCostMs="+roleNanos.entries.sortedByDescending { it.value }
            .joinToString { (role,nanos)->"$role=${nanos/1_000_000L}:${outcomes[role]?.name ?: "UNRESOLVED"}" })
        val unresolved=requested-done
        if(unresolved.isNotEmpty())LogUtil.warn("动态合同待验证: "+unresolved.joinToString())
        return Result(verified,popup,quality,controller,prepared,live+listOfNotNull(liveRaw),
            "DEX fingerprint="+id.take(12)+" reused="+reused.size+" requested="+requested.size+
                " complete="+done.size+" inspected="+entries.size+" ms="+(SystemClock.uptimeMillis()-scanStarted),
            unresolved.isNotEmpty() || menuOwner==null || hostOwner==null)
    }
}

