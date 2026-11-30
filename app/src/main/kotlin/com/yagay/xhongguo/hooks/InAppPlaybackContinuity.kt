package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Field

/**
 * Keep one verified native playback session alive during in-app navigation.
 * Never swallow stop/release, move video views, or force foreground launches.
 * The native series manager handles actual series exits separately.
 */
internal object InAppPlaybackContinuity {
    private val main = Handler(Looper.getMainLooper())
    private val retiredTasks=EpochTaskGroup(main)
    private val wrapperTasks=EpochTaskGroup(main)
    private val restoreTasks=EpochTaskGroup(main)
    private data class SurfaceRetirement(val engine:WeakReference<Any>,val generation:Long,val videoId:String?,val lease:ReversibleSurfaceLease)
    private val surfaceRestores=SurfaceRestorationCore<SurfaceRetirement>()
    @Volatile var enabled = false
        private set
    private data class Contract(val engine: NativeHostRead, val set: Method, val flag: Field,
        val mayBind:(Any)->Boolean={true})
    @Volatile private var contract: Contract? = null
    @Volatile private var dynamicPauseBound=false
    fun refreshDiscoveredSurfaceContract(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,version:String?) {
        if(!dynamicPauseBound && !NativeRuntimeProfile.reference(loader))safely("dynamic-continuity-retry") {
            installDynamicPause(module,loader,audit,version)
        }
        if(!onMain() || !dynamicPauseBound || held!=null || contract!=null)return
        val host=NativeHostContractResolver.resolve(loader) ?: return
        val flag=NativeSurfaceFlagContract.resolveForContinuity(loader)?.takeIf { it.owner==host.wrapper } ?: return
        contract=Contract(host.engineRead(),flag.setter,flag.flag,flag::canRoundTrip)
    }
    private var wrapperRef = WeakReference<Any>(null)
    private var foreground = WeakReference<Activity>(null)
    private data class Hold(val engine: Any, val owner: Activity, val reason: String,
        val began: Long, val generation:Long, val videoId:String?, val surface:ReversibleSurfaceLease=ReversibleSurfaceLease()) {
        val wrapper get()=surface.wrapper
    }
    @Volatile private var held: Hold? = null
    private var playerNavigationUntil = 0L
    private var internalUntil = 0L
    private var userLeaving = false
    private var invisibleDepth = 0
    private val navigationEvidence=ContinuityNavigationEvidence<Activity>()
    private fun clearDetail()=navigationEvidence.clearDetail()
    private fun returnSeriesPresentation(owner:Activity) {
        if(!InAppMiniPlayer.displayEnabled ||
            !(PageMiniPresentation.hasPresentation(owner) || InAppAudioBar.hasPage(owner)))return
        PageMiniPresentation.returnedToPlayer(owner)
        InAppAudioBar.returnedToPlayer(owner)
        clearDetail()
        if(held?.owner===owner && held?.reason?.startsWith("continuity-series")==true)
            clear("outer-series-selected")
        LogUtil.incr("seriesMiniReturnToPlayer")
        log("全集外层 pager 返回正常播放页，已取消小窗挂载")
    }
    private var lastPauseTraceAt = 0L
    private data class Retired(
        val engine: WeakReference<Any>, val owner: WeakReference<Activity>,
        val successor: WeakReference<Any>, val successorOwner: WeakReference<Activity>,
        val videoId: String?, val successorGeneration:Long
    )
    @Volatile private var retired: Retired? = null
    fun isHandoffPause(candidate:Any?):Boolean=NativeTransitionContext.matches(candidate)
    // J2 is the official feed-to-series business transition, not a generic
    // lifecycle event. q() is scoped to the current adapter only.
    private data class NativeEntry(val adapter: Any, val engine: Any?, var shared: Boolean = false)
    private val nativeEntry = ThreadLocal<NativeEntry?>()
    private val nativeBusinessPause = ThreadLocal<Boolean>()
    fun isNativeBusinessPause() = nativeBusinessPause.get() == true
    private fun pauseForLaunch(old: Any, wrapper: Any?, reason: String) {
        if (!NativePlaybackSession.playing(old) || NativeSeriesMiniBridge.ownsEngine(old)) return
        safely("native-launch-pause") {
            if(PlaybackTransport.pauseRetired(old,wrapper,videoId=NativePlaybackSession.videoId(old))) {
                LogUtil.incr("continuityNativeLaunchPause")
                log("不同剧集启动前暂停原会话 reason=$reason engine="+System.identityHashCode(old))
            }
        }
    }
    private fun knownSeriesId(owner: Activity?, engine: Any): String? {
        return MediaMetadataRepository.seriesId(owner,engine)
    }

    @Volatile private var nativeEntryReady=false
    private var nativeEntryBinding:NativeEntryContract.Binding?=null
    /** Independent of optional visibility hooks. No static singleton reads. */
    @Synchronized fun installNativeEntry(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                           publish: (Any,String,Activity?) -> Unit) {
        if(pkg!=TargetNames.CN_PACKAGE)return
        val resolved=NativeEntryContract.resolve(loader) ?: return
        val registered=nativeEntryBinding
        if(registered!=null && !registered.samePhysical(resolved)) {
            com.yagay.xhongguo.FeatureTrace.route("continuity-native-entry-contract",com.yagay.xhongguo.FeatureTrace.Stage.BLOCKED,"conflicting registered contract")
            return
        }
        if(nativeEntryReady)return
        val binding=registered ?: resolved
        nativeEntryBinding=binding
        try {
            val access=binding.access
            val adapter=access.adapter
            val getHandler=access.getHandler
            val adapterContext=access.context
            fun activityOf(obj: Any?): Activity? {
                var ctx = runCatching { adapterContext.get(obj) as? Context }.getOrNull()
                repeat(8) {
                    val value = ctx
                    if (value is Activity) return value
                    if (value !is android.content.ContextWrapper) return null
                    val baseContext = value.baseContext
                    if (baseContext === value) return null
                    ctx = baseContext
                }
                return null
            }
            val wrapperField=access.activeWrapper
            val getEngine=binding.engine
            val entry=binding.open
            val pause=binding.pause
            val cache=binding.cache
            val restore=binding.restore
            fun actual(obj: Any?): Any? = runCatching {
                if (obj == null || !adapter.isInstance(obj)) null
                else wrapperField.get(getHandler.invoke(obj))?.let { getEngine.invoke(it) }
            }.getOrNull()
            fun hook(m: Method,name: String,block: (XposedInterface.Chain)->Any?) =
                audit.attempt(name,m.toGenericString()) {
                    NativeHookRegistrar.install(module,m,name,Hooker { chain -> block(chain) })
                }
            val e = hook(entry,"continuity-native-series-entry") { chain ->
                val obj = chain.thisObject
                if (!nativeEntryReady || !enabled || !onMain() || obj == null) chain.proceed()
                else {
                    val previous = nativeEntry.get()
                    val scope = NativeEntry(obj,actual(obj))
                    UiWorkBudget.beginSeriesHandoff(actual(obj),activityOf(obj))
                    nativeEntry.set(scope)
                    try {
                        // Let the native implementation decide whether to cache
                        // the current VID, including its SurfaceView transition.
                        chain.proceed()
                    } finally {
                        log("官方 J2 结束 shared=" + scope.shared)
                        if (previous == null) nativeEntry.remove() else nativeEntry.set(previous)
                    }
                }
            }
            val q = hook(pause,"continuity-native-adapter-pause") { chain ->
                val scope = nativeEntry.get()
                val selected = nativeEntryReady && enabled && scope != null && scope.adapter === chain.thisObject
                if (!selected) chain.proceed()
                else {
                    val old = actual(chain.thisObject)
                    if (held?.engine === old) clear("official-adapter-q")
                    if (navigationEvidence.drawerEngine() === old) clearDrawer()
                    val previousBusiness=nativeBusinessPause.get()
                    nativeBusinessPause.set(true)
                    try {
                        NativeTransitionContext.withOldEngine(old) {
                            LogUtil.incr("continuityNativeAdapterPause")
                            log("放行官方 J2 -> q 主动暂停 shared="+scope?.shared)
                            chain.proceed()
                        }
                    } finally {
                        if(previousBusiness==null)nativeBusinessPause.remove() else nativeBusinessPause.set(previousBusiness)
                    }
                }
            }
            val z = hook(cache,"continuity-native-share-cache") { chain ->
                val scope = nativeEntry.get()
                val selected = nativeEntryReady && enabled && scope != null && scope.adapter === chain.thisObject &&
                    chain.getArg(1) == "share_current_player"
                val result = chain.proceed()
                if (selected && scope != null) {
                    scope.shared = true
                    LogUtil.incr("continuityNativeShareCache")
                    log("官方 Z2 共享缓存路径已执行；不主动暂停原共享实例")
                }
                result
            }
            val y = hook(restore,"continuity-native-share-restore") { chain ->
                val result = chain.proceed()
                if (nativeEntryReady && PlaybackCoordinator.continuityRequested() && result == true && onMain()) {
                    val obj = chain.thisObject
                    val candidate = actual(obj)
                    val owner = activityOf(obj)
                    LogUtil.incr("continuityNativeShareRestored")
                    val transferred = candidate != null && owner != null &&
                        NativePlaybackSession.confirmSharedOwner(candidate,owner,publish)
                    if(transferred && candidate!=null && owner!=null)UiWorkBudget.seriesAdopted(candidate,owner)
                    if (transferred && obj != null && candidate != null) safely("shared-wrapper") {
                        val actualWrapper = wrapperField.get(getHandler.invoke(obj))
                        if (actualWrapper != null && getEngine.invoke(actualWrapper) === candidate)
                            wrapperRef = WeakReference(actualWrapper)
                    }
                    log("官方 Y4 共享恢复 engine=" + candidate?.let { System.identityHashCode(it) } +
                        " owner=" + owner?.javaClass?.simpleName + " adopted=$transferred")
                }
                result
            }
            nativeEntryReady = e && q && z && y
            log("官方刷剧进入全集交接合同 version=$version ready=$nativeEntryReady")
        } catch (e: Throwable) { LogUtil.error("官方刷剧进入全集交接合同绑定失败",e) }
    }

    /** A new engine has actually started, not merely been allocated/preloaded.
     * Pause the exact previous engine, even if navigation already cleared its Hold.
     * Snapshot must already point at the successor so old callbacks cannot take ownership. */
    fun onConfirmedReplacement(previous: Any?, previousOwner: Activity?, next: Any,
                               nextOwner: Activity?, previousVideoId: String?) {
        if (!PlaybackCoordinator.continuityRequested() || !onMain() || previous == null || previous === next ||
            !NativePlaybackSession.isEngine(previous) || NativeSeriesMiniBridge.ownsEngine(previous)) return
        if (held?.engine === previous) clear("confirmed-player-replacement")
        if (navigationEvidence.drawerEngine() === previous) clearDrawer()
        val record = Retired(WeakReference(previous),WeakReference(previousOwner),
            WeakReference(next),WeakReference(nextOwner),previousVideoId,NativePlaybackSession.generation())
        retiredTasks.cancel()
        retired = record
        fun pausePrevious() {
            if (!PlaybackCoordinator.continuityRequested() || retired !== record || NativePlaybackSession.engine() !== next ||
                NativePlaybackSession.generation()!=record.successorGeneration ||
                NativeSeriesMiniBridge.ownsEngine(previous) || !NativePlaybackSession.playing(previous)) return
            // Do not turn a legitimately reused engine back off when its video changed.
            if (record.videoId != null && NativePlaybackSession.videoId(previous) != record.videoId) return
            safely("player-handoff-pause") {
                if(PlaybackTransport.pauseRetired(previous,successor=next,videoId=record.videoId)) {
                    LogUtil.incr("continuityOldEnginePause")
                    log("新播放器已接管，暂停旧实例 old="+System.identityHashCode(previous)+
                        " new="+System.identityHashCode(next))
                }
            }
        }
        pausePrevious()
        // One bounded confirmation/retry for asynchronous native pause. Never
        // keep pausing an engine after ownership changed again.
        retiredTasks.postDelayed({
            if (retired !== record || NativePlaybackSession.engine() !== next ||
                NativePlaybackSession.generation()!=record.successorGeneration) return@postDelayed
            if (NativePlaybackSession.playing(previous)) pausePrevious()
            log("播放器交接确认 oldState=" + NativePlaybackSession.state(previous) +
                " newState=" + NativePlaybackSession.state(next))
        },250L)
    }

    /** Prevent a retired page's delayed resume from reviving its same video
     * over the currently confirmed different page. Allow native reuse for
     * a different video and normal navigation back to its original owner. */
    fun blocksRetiredStart(candidate: Any?, activity: Activity?): Boolean {
        val r = retired ?: return false
        if (!PlaybackCoordinator.continuityRequested() || !onMain() || candidate == null || r.engine.get() !== candidate ||
            activity == null || r.owner.get() == null || r.owner.get() === activity ||
            r.successorOwner.get() !== activity || r.successor.get() !== NativePlaybackSession.currentFor(activity) ||
            r.successorGeneration!=NativePlaybackSession.generation() || r.videoId == null || NativePlaybackSession.videoId(candidate) != r.videoId ||
            NativeSeriesMiniBridge.ownsEngine(candidate)) return false
        LogUtil.incr("continuityRetiredStartBlocked")
        log("阻止已交接的旧页面延迟恢复播放 engine=" + System.identityHashCode(candidate))
        return true
    }
    private fun clearDrawer()=navigationEvidence.clearDrawer()
    private fun openDrawer(owner:Activity,engine:Any?) {
        val at=SystemClock.uptimeMillis()
        navigationEvidence.openDrawer(owner,engine,at)
        internalUntil=at+2500L
    }

    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
    private fun log(message: String) = LogUtil.info("持续播放 V2: $message")
    private fun playerPage(a: Activity?) =
        NativeBusinessResolver.page(a, NativePlaybackSession.engine()) != NativeBusinessResolver.Page.UNKNOWN
    private fun valid(a: Activity?) = a != null && !a.isFinishing && !a.isDestroyed
    private fun currentEngine(a: Activity?) = NativePlaybackSession.currentFor(a)
        ?: a?.let { SystemMediaBridge.currentMiniEngine(it) }
    private fun safely(reason: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { LogUtil.error("持续播放 V2: $reason",e) }
    }

    fun configure(context: Context, requested: Boolean) {
        if (enabled && !requested) {
            clear("disabled")
            clearDetail()
            retiredTasks.cancel()
            retired = null
            clearDrawer()
            wrapperRef.clear()
            internalUntil = 0L
            playerNavigationUntil = 0L
        }
        if(enabled!=requested)log("应用内持续播放配置 enabled=$requested")
        enabled = requested
    }

    private fun bindWrapper(h: Hold, w: Any?) {
        val c = contract ?: return
        if (w == null || h.wrapper === w || c.engine.invoke(w) !== h.engine || !onMain()) return
        if(!drainSurfaceRestores())return
        if(!c.mayBind(w)) {
            com.yagay.xhongguo.FeatureTrace.route("continuity-surface-contract",
                com.yagay.xhongguo.FeatureTrace.Stage.BLOCKED,"live flag baseline diverged")
            return
        }
        // Restore an old wrapper before replacing its reversible lease.
        // If ownership changed or release has occurred, never write its flag.
        val applied=h.surface.bind(w,{ target->c.flag.getBoolean(target) },
            { target,value->c.set.invoke(target,value) },
            { target->surfaceOwned(h,c,target) })
        if(applied) {
            LogUtil.incr("continuityWithoutSurface")
            log("已开启原生无 Surface 播放 reason=" + h.reason)
        }
    }
    private fun surfaceOwned(h:Hold,c:Contract,w:Any):Boolean =
        surfaceOwned(h.engine,h.generation,h.videoId,c,w)
    private fun surfaceOwned(engine:Any,generation:Long,videoId:String?,c:Contract,w:Any):Boolean =
        c.engine.invoke(w)===engine && NativeMetadataAccess.call(engine,"isReleased")!=true &&
            !NativeSeriesMiniBridge.ownsEngine(engine) &&
            (videoId==null || NativePlaybackSession.videoId(engine)==videoId) &&
            (NativePlaybackSession.engine()!==engine || NativePlaybackSession.generation()==generation)

    private fun drainSurfaceRestores():Boolean {
        if(!onMain())return false
        return surfaceRestores.drain { record ->
            val c=contract
            val engine=record.engine.get()
            if(c==null && engine!=null && record.lease.wrapper!=null)return@drain false
            val result=runCatching {
                record.lease.restore({ target,value->requireNotNull(c).set.invoke(target,value) },
                    { target->c!=null && engine!=null &&
                        surfaceOwned(engine,record.generation,record.videoId,c,target) })
            }
            if(result.isFailure) {
                com.yagay.xhongguo.FeatureTrace.route("continuity-surface-restore",
                    com.yagay.xhongguo.FeatureTrace.Stage.ERROR,result.exceptionOrNull()?.javaClass?.simpleName ?: "unknown")
            }
            result.isSuccess
        }
    }
    private fun retireSurface(h:Hold) {
        if(h.wrapper==null)return
        val record=SurfaceRetirement(WeakReference(h.engine),h.generation,h.videoId,h.surface)
        val work=Runnable {
            surfaceRestores.offer(record)
            if(drainSurfaceRestores())return@Runnable
            restoreTasks.cancel()
            for(delay in longArrayOf(120L,350L,1000L))restoreTasks.postDelayed({
                if(drainSurfaceRestores())restoreTasks.cancel()
            },delay)
        }
        if(onMain())work.run() else main.post(work)
    }
    private fun clear(reason: String) {
        wrapperTasks.cancel()
        if(reason!="native-pause" && reason!="audio-interruption")PlayerVisibilityController.cancel()
        if(reason!="native-pause" && reason!="audio-interruption")
            InAppAudioBar.clearPage(reason)
        val h = held ?: return
        held = null
        if (reason != "native-pause" && reason != "audio-interruption")
            PageMiniPresentation.hide(reason,h.engine)
        retireSurface(h)
        log("结束导航保护 reason=$reason previous=" + h.reason)
    }
    private fun begin(a: Activity, reason: String) {
        if (!enabled || !onMain() || nativeEntry.get() != null || isNativeBusinessPause() ||
            !valid(a) || userLeaving ||
            AudioFocusCoordinator.blocksPauseProtection() || !PlaybackCoordinator.permitsAutomaticPlayback()) return
        val e = currentEngine(a) ?: return
        // Album activities may lose the visible fragment during navigation;
        // the exact confirmed owner still identifies that native playback page.
        if(!playerPage(a) && !(NativePlaybackSession.currentFor(a)===e &&
            NativeMetadataAccess.extendsType(a.javaClass,
                "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity"))) return
        if (!NativePlaybackSession.confirmedPlaying(e) || NativeSeriesMiniBridge.ownsEngine(e)) return
        val explicit=reason.startsWith("tab:") || reason.startsWith("activity:") ||
            reason.contains("drawer") || reason.startsWith("continuity-series")
        if(SystemClock.uptimeMillis()<playerNavigationUntil) {
            if(!explicit || NativePlaybackSession.currentFor(a)!==e) return
            playerNavigationUntil=0L
        }
        val old = held
        if (old?.engine === e && old.owner === a && old.generation==NativePlaybackSession.generation()) {
            observePresentation(old)
            return
        }
        clear("replace-hold")
        FeatureFaultGuard.run("media-before-navigation") { MediaMetadataRepository.beforeNavigation(a,e) }
        val h = Hold(e,a,reason,SystemClock.uptimeMillis(),NativePlaybackSession.generation(),NativePlaybackSession.videoId(e))
        held = h
        safely("initial-wrapper") {
            val observed=NativeHostContractResolver.observedWrapper(e)
            bindWrapper(h,observed ?: wrapperRef.get())
        }
        LogUtil.incr("inAppContinuityNavigation")
        log("已确认原生播放会话 reason=$reason")
        observePresentation(h)
    }
    /** Pause arbitration may establish an audio/surface lease but never
     * directly selects a presentation. Only verified visibility does. */
    private fun observePresentation(h:Hold) {
        if(held!==h || h.generation!=NativePlaybackSession.generation())return
        if(!InAppMiniPlayer.displayEnabled && !InAppAudioBar.enabled)return
        PlayerVisibilityController.watch(h.owner,h.engine,{ foreground.get() ?: h.owner },
            { enabled && !userLeaving && held===h && h.generation==NativePlaybackSession.generation() },
            { state->
                if(held!==h || h.generation!=NativePlaybackSession.generation())return@watch
                if(state==PlayerVisibilityPolicy.State.NORMAL) {
                    // First restore the native page, then release the
                    // scoped no-Surface lease. This also works after a user pause.
                    PageMiniPresentation.returnedToPlayer(h.owner)
                    InAppAudioBar.returnedToPlayer(h.owner)
                    if(held===h)clear("visibility-normal")
                } else if(state==PlayerVisibilityPolicy.State.HIDDEN && held===h &&
                    NativePlaybackSession.confirmedPlaying(h.engine)) {
                    PageMiniPresentation.navigationStarted(h.owner)
                    presentHidden(h)
                }
            })
    }
    private fun presentHidden(h: Hold,attempt:Int=0) {
        if(held!==h || h.generation!=NativePlaybackSession.generation())return
        val target=foreground.get() ?: h.owner
        if(PlayerVisibilityController.resolve(h.owner,target,h.engine)!=PlayerVisibilityPolicy.State.HIDDEN)return
        // Audio presentation needs only the confirmed engine, not a video
        // Surface transfer contract. Keep those two capabilities independent.
        if(InAppAudioBar.enabled) {
            InAppAudioBar.requestPage(h.owner,h.engine,h.reason)
            return
        }
        if (!InAppMiniPlayer.displayEnabled) return
        val wrapper=h.wrapper ?: NativeHostContractResolver.observedWrapper(h.engine)
        if(wrapper==null) {
            // Tab touch can arrive before the first confirmed wrapper/frame.
            // Don't lock this navigation into audio-only on the first miss.
            if(attempt<4) {
                wrapperTasks.cancel()
                wrapperTasks.postDelayed({
                if(held===h && enabled && !userLeaving && NativePlaybackSession.engine()===h.engine &&
                    h.generation==NativePlaybackSession.generation())presentHidden(h,attempt+1)
                },180L)
            } else InAppAudioBar.fallback(h.owner,h.engine,h.reason)
            return
        }
        wrapperTasks.cancel()
        safely("late-wrapper") { bindWrapper(h,wrapper) }
        PageMiniPresentation.schedule(h.owner,h.engine,wrapper,
            { foreground.get() ?: h.owner },
            { held === h && enabled && !userLeaving && NativePlaybackSession.engine() === h.engine &&
                h.generation==NativePlaybackSession.generation() },
            h.reason)
    }
    fun onDisplayModeChanged() {
        if (!InAppMiniPlayer.displayEnabled) PageMiniPresentation.hide("audio-mode")
        held?.let { observePresentation(it) }
    }
    fun beforeTab(a: Activity, tab: String) {
        if (!enabled) return
        if (tab == "首页") {
            PlayerVisibilityController.feedNavigation(a)
            clearDrawer()
            // Native selection/visible-host evidence, not touch alone,
            // returns page-owned video. Manager takeover remains explicit.
            held?.let { observePresentation(it) }
            NativeSeriesMiniBridge.onExplicitHome(a)
        }
        else {
            // Touch is only a hint: actual native feed invisibility or
            // host visibility must confirm a change before mounting.
            PlayerVisibilityController.feedNavigation(a)
            internalUntil = SystemClock.uptimeMillis() + 2500L
            begin(a,"tab:$tab")
        }
    }
    fun beforeLaunch(a: Activity?, intent: Intent?) {
        if (!enabled || a == null || intent == null) return
        val target = intent.component ?: runCatching { intent.resolveActivity(a.packageManager) }.getOrNull() ?: return
        if (target.packageName != a.packageName || intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) return
        UiWorkBudget.navigation("activity-launch")
        val type = runCatching { Class.forName(target.className,false,a.classLoader) }.getOrNull()
        if (NativeBusinessResolver.knownPage(type) != NativeBusinessResolver.Page.UNKNOWN ||
            target.className in setOf(NativeHookContract.MAIN,NativeHookContract.SERIES)) {
            val previous = held
            val scope = nativeEntry.get()
            PageMiniPresentation.hide("native-player-launch")
            NativeSeriesMiniBridge.hideDisplay("native-player-launch")
            clearDrawer()
            clearDetail()
            clear("native-player-launch")
            playerNavigationUntil = SystemClock.uptimeMillis() + 5000L
            // J2 already decides same-VID reuse and calls q itself. Never
            // interfere with a shared player. For other explicit series
            // routes, only pre-pause a held session if IDs prove different.
            if (scope == null && previous != null && onMain() &&
                NativeBusinessResolver.knownPage(type) == NativeBusinessResolver.Page.SERIES &&
                NativePlaybackSession.engine() === previous.engine) {
                val targetId = runCatching { intent.getStringExtra("short_series_id") }
                    .getOrNull()?.takeIf { it.isNotBlank() }
                val oldId = runCatching { knownSeriesId(previous.owner,previous.engine) }.getOrNull()
                if (targetId != null && oldId != null && targetId != oldId) {
                    pauseForLaunch(previous.engine,previous.wrapper,"different-series-id")
                } else log("非 J2 全集入口身份未证明不同；保留原生共享及确认后接管兜底")
            }
            return
        }
        internalUntil = SystemClock.uptimeMillis() + 2500L
        begin(a,"activity:" + target.className.substringAfterLast('.'))
    }
    fun beforeActivityPause(a: Activity?) {
        if (a == null || !enabled || userLeaving) return
        if (SystemClock.uptimeMillis() <= internalUntil) begin(a,"internal-activity-pause")
    }
    fun onUserLeave(a: Activity?) {
        // Home/Recents/external navigation are governed by the existing
        // background mode. Explicit in-app Activity transitions remain armed.
        if (SystemClock.uptimeMillis() <= internalUntil) return
        userLeaving = true
        clearDrawer()
        clear("external-user-leave")
    }
    fun onResumed(a: Activity?) {
        if (a == null) return
        drainSurfaceRestores()
        foreground = WeakReference(a)
        if (retired?.owner?.get() === a) { retiredTasks.cancel(); retired = null }
        userLeaving = false
        if (!enabled) return
        if(NativePlaybackSession.confirmedPlaying(NativePlaybackSession.currentFor(a)))
            playerNavigationUntil=0L
        PageMiniPresentation.onResumed(a)
        InAppAudioBar.onPageResumed(a)
        PlayerVisibilityController.wake()
        val h = held ?: return
        if (a !== h.owner && playerPage(a)) clear("another-player-page")
        else observePresentation(h)
    }
    fun onDestroyed(a: Activity?) {
        if (a != null) {
            PlayerVisibilityController.destroyed(a)
            PageMiniPresentation.onDestroyed(a)
            InAppAudioBar.onPageDestroyed(a)
        }
        if (foreground.get() === a) foreground.clear()
        if (navigationEvidence.drawerOwner() === a) clearDrawer()
        if (held?.owner === a) { clearDetail(); clear("owner-destroyed") }
    }
    fun cancelAudioRecovery() { clearDetail(); clearDrawer(); clear("audio-interruption") }

    /** Transfer internal navigation protection to the existing background
     * backend. Never resume here: it owns its single recovery budget. */
    fun onProcessBackground(backgroundEnabled: Boolean) {
        PlayerVisibilityController.cancel()
        PageMiniPresentation.hide("background")
        InAppAudioBar.hideWindow()
        NativeSeriesMiniBridge.hideDisplay("background")
        userLeaving = true
        internalUntil = 0L
        clearDrawer()
        val h = held
        if (backgroundEnabled) {
            // Keep the verified no-surface lease until foreground return;
            // internal pause arbitration is disabled while backgrounded.
            return
        }
        clear("background-disabled")
        val manager = NativeSeriesMiniBridge.managerEngine()
        if (enabled && NativeSeriesMiniBridge.audioOwned(manager)) {
            if(manager!=null && NativePlaybackSession.playing(manager))
                PlaybackTransport.send(manager,false,PlaybackTransport.Reason.BACKGROUND)
        } else if(enabled) {
            val current=NativePlaybackSession.engine()
            if(current!=null)pauseForLaunch(current,h?.takeIf { it.engine===current }?.wrapper,"background-disabled")
        }
    }
    fun onProcessForeground() {
        userLeaving = false
        clear("foreground-return")
    }
    fun observeEngine(engine: Any?, action: String, activity: Activity?) {
        if (!enabled || engine == null) return
        PageMiniPresentation.onEngine(engine,action,activity)
        PlayerVisibilityController.engineEvent(engine,action)
        if (action == "play" && activity != null && NativePlaybackSession.currentFor(activity) === engine) {
            playerNavigationUntil = 0L
            userLeaving = false
            // Establish the logical session on real playback/ownership transfer.
            // The W flag remains a scoped surface lease, not always-on playback.
            val old = held
            if (old != null && (old.engine !== engine || old.owner !== activity || old.generation!=NativePlaybackSession.generation())) clear("session-owner-changed")
            log("已确认持续播放会话 owner=" + activity.javaClass.simpleName +
                " generation=" + NativePlaybackSession.generation())
        }
        if ((action == "play" || action == "start") && navigationEvidence.drawerEngine() !== engine) clearDrawer()
        if (navigationEvidence.drawerEngine() === engine && (action == "pause" || action == "stop" || action.startsWith("release"))) clearDrawer()
        if (navigationEvidence.detailEngine() != null && ((action == "play" && navigationEvidence.detailEngine() !== engine) ||
                (navigationEvidence.detailEngine() === engine && (action == "pause" || action == "stop" || action.startsWith("release"))))) clearDetail()
        val h = held ?: return
        if ((action == "play" || action == "start") && engine !== h.engine) clear("new-engine")
        if (engine === h.engine && (action == "pause" || action == "stop" || action.startsWith("release")))
            clear("native-$action")
    }

    /** The outer detail pager settles asynchronously after onInvisible.
     * Require the already armed series hold and both business/outer-pager
     * frames; the inner episode ViewPager2 must remain free to pause/release. */
    private fun seriesDetailPagerPause(candidate:Any?,stack:Array<StackTraceElement>):Boolean {
        val h=held ?: return false
        if(candidate==null || h.engine!==candidate ||
            NativePlaybackSession.currentFor(h.owner)!==candidate ||
            NativeBusinessResolver.knownPage(h.owner.javaClass)!=NativeBusinessResolver.Page.SERIES ||
            !h.reason.startsWith("continuity-series")) return false
        val fragment=stack.indexOfFirst {
            it.className==NativeHookContract.FRAGMENT && it.methodName=="a1"
        }
        val outer=stack.indexOfFirst {
            it.className==NativeFamilyContract.modern.page.outer && it.methodName=="onPageScrollStateChanged"
        }
        return fragment>=0 && outer>fragment && stack.drop(outer+1).any {
            it.className=="androidx.viewpager.widget.ViewPager" &&
                it.methodName=="dispatchOnScrollStateChanged"
        }
    }
    internal fun lifecycleStack(candidate:Any?,operation:PlaybackStopPolicy.Operation=PlaybackStopPolicy.Operation.PAUSE,
                                stack:Array<StackTraceElement> = Thread.currentThread().stackTrace): Boolean {
        if (stack.any { it.methodName in setOf("onAudioFocusChange","onCompletion","onError","release","playNext") ||
            (operation==PlaybackStopPolicy.Operation.PAUSE && it.methodName=="stop") ||
            (it.className == NativeHookContract.SERIES && it.methodName in setOf("finish","onCreate","onResume")) }) return false
        if(seriesDetailPagerPause(candidate,stack)) {
            LogUtil.incr("continuitySeriesDetailPager")
            log("全集详情外层 ViewPager 延迟暂停纳入统一保护")
            return true
        }
        return invisibleDepth > 0 || stack.any {
            it.className == NativeFamilyContract.reference.page.outer && it.methodName == "onPageScrollStateChanged" ||
                it.className == "sw3.f" && it.methodName == "onDrawerOpened"
        } || stack.any {
            (it.className.startsWith("com.dragon.read.") || it.className.startsWith("androidx.") ||
                it.className.startsWith("com.ss.android.videoshop.") || it.className == "j65.v1") &&
                (it.methodName in setOf("onPause","onStop","onHiddenChanged","onInvisible","onContextInvisible",
                    "setUserVisibleHint","onTabUnselected","onLifeCycleOnPause","onLifeCycleOnStop",
                    "onWindowVisibilityChanged","onVisibilityChanged") ||
                    it.className == "j65.v1" && it.methodName == "a" ||
                    it.className.endsWith("VideoFeedTabFragmentImpl") && it.methodName in setOf("U0","df","E4"))
        }
    }
    fun canProtectCurrent(candidate:Any?,confirmed:Boolean=NativePlaybackSession.confirmedPlaying(candidate)):Boolean {
        if(!enabled || !onMain() || candidate==null || userLeaving ||
            !confirmed ||
            SystemClock.uptimeMillis()<playerNavigationUntil) return false
        if(NativeSeriesMiniBridge.audioOwned(candidate))return true
        return valid(NativePlaybackSession.owner()) && !NativeSeriesMiniBridge.ownsEngine(candidate)
    }
    fun keepLifecyclePause(candidate:Any?,decision:PauseDecisionContext):Boolean {
        val allowUnclassified=decision.permission.reason==PlaybackStopPolicy.Reason.DEFAULT_PROTECTION
        if(!decision.permission.protect || decision.generation!=NativePlaybackSession.generation() ||
            !enabled || !onMain() || nativeEntry.get()!=null || isNativeBusinessPause() || isHandoffPause(candidate) ||
            candidate==null || AudioFocusCoordinator.interrupted() || !PlaybackCoordinator.permitsAutomaticPlayback() ||
            PlaybackTransport.inProgress() || SystemMediaBridge.userTransportActive() ||
            (!allowUnclassified && !decision.evidence.lifecycle))return false
        // Revalidate live engine identity, not the already evaluated stack.
        if(!canProtectCurrent(candidate))return false
        if(NativeSeriesMiniBridge.audioOwned(candidate))return allowUnclassified
        val owner = NativePlaybackSession.owner() ?: return false
        if (!valid(owner) || NativeSeriesMiniBridge.ownsEngine(candidate)) return false
        // No page-specific arm is required: verified current session plus
        // native lifecycle evidence is sufficient. Explicit pause and exit
        // still go through native business/ownership gates.
        if (held?.engine !== candidate || held?.owner !== owner || held?.generation!=decision.generation)
            begin(owner,"confirmed-session-lifecycle")
        val h = held
        // The UI hold is best effort; a confirmed current session is the
        // playback authority, even when the original fragment is invisible.
        if (h?.engine !== candidate || h.owner !== owner || h.generation!=decision.generation) {
            if(!allowUnclassified)return false
            LogUtil.incr("continuityDefaultWithoutPresentation")
            return true
        }
        LogUtil.incr("inAppContinuityLifecyclePause")
        log("保留已确认会话的页面生命周期播放 reason=" + h.reason)
        return true
    }

    /** Diagnostic only: an unclassified native pause must still be honored.
     * This captures obfuscated business frames without a repeated log flood. */
    fun observeUnclassifiedPause(candidate: Any?,call:PauseCallEvidence?=null) {
        if (!enabled || candidate == null || candidate !== NativePlaybackSession.engine()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastPauseTraceAt < 750L) return
        lastPauseTraceAt = now
        val trace = (call?.stack ?: Thread.currentThread().stackTrace).filter {
            !it.className.startsWith("java.") && !it.className.startsWith("android.os.") &&
                !it.className.startsWith("com.yagay.")
        }.take(24).joinToString(" <- ") { it.className + "." + it.methodName }
        log("原生暂停放行 drawer=" + (navigationEvidence.drawerEngine() === candidate) +
            " hold=" + (held?.engine === candidate) + " stack=" + trace)
    }

    /** 74767 classes17.dex: the main left drawer independently calls
     * e04.f.r -> lv4.c.n to pause before the feed callbacks can arm a hold.
     * Scope arbitration to its real opened callback, not every drawer globally.
     * No dependency on the video host resolver or Surface lease. */
    private fun installModernMainDrawer(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val type=Class.forName("e04.f",false,loader)
        val owner=type.getDeclaredField("a").apply {
            require(this.type==Activity::class.java && !java.lang.reflect.Modifier.isStatic(modifiers))
            isAccessible=true
        }
        val resumeFlag=type.getDeclaredField("h").apply {
            require(this.type==Boolean::class.javaPrimitiveType && !java.lang.reflect.Modifier.isStatic(modifiers))
            isAccessible=true
        }
        fun callback(name:String)=type.getDeclaredMethod(name,android.view.View::class.java).apply {
            require(returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
        }
        val opened=callback("onDrawerOpened")
        val closed=callback("onDrawerClosed")
        var ready=false
        val openBound=audit.attempt("continuity-main-drawer-open-74767",opened.toGenericString()) {
            NativeHookRegistrar.install(module,opened,"xh_continuity_main_drawer_open_74767",Hooker { chain ->
                    val obj=chain.thisObject
                    val a=runCatching { owner.get(obj) as? Activity }.getOrNull()
                    val e=currentEngine(a)
                    val eligible=ready && enabled && onMain() && a!=null && e!=null &&
                        NativeBusinessResolver.knownPage(a.javaClass)==NativeBusinessResolver.Page.FEED &&
                        NativePlaybackSession.currentFor(a)===e && NativePlaybackSession.confirmedPlaying(e) &&
                        !userLeaving && !AudioFocusCoordinator.blocksPauseProtection() &&
                        PlaybackCoordinator.permitsAutomaticPlayback()
                    if(!eligible || a==null || e==null || obj==null)chain.proceed()
                    else {
                        openDrawer(a,e)
                        safely("modern-main-drawer-begin") { begin(a,"native-main-drawer") }
                        val scoped=held?.engine===e && held?.owner===a
                        if(scoped)invisibleDepth++
                        try {
                            val result=chain.proceed()
                            if(scoped && NativePlaybackSession.currentFor(a)===e &&
                                NativePlaybackSession.playing(e))safely("modern-main-drawer-resume-flag") {
                                // No pause occurred: prevent the native close callback
                                // from accidentally resuming a subsequent user pause.
                                resumeFlag.setBoolean(obj,false)
                                LogUtil.incr("continuityActualDrawerProtected")
                                log("74767 主侧栏播放保护成功 engine="+System.identityHashCode(e))
                            }
                            result
                        }finally { if(scoped)invisibleDepth-- }
                    }
                })
        }
        val closeBound=audit.attempt("continuity-main-drawer-close-74767",closed.toGenericString()) {
            NativeHookRegistrar.install(module,closed,"xh_continuity_main_drawer_close_74767",Hooker { chain ->
                    val a=runCatching { owner.get(chain.thisObject) as? Activity }.getOrNull()
                    val selected=ready && onMain() && a!=null && navigationEvidence.drawerOwner()===a
                    try { chain.proceed() }finally {
                        if(selected && a!=null) {
                            clearDrawer()
                            PlayerVisibilityController.wake()
                        }
                    }
                })
        }
        ready=openBound && closeBound
        log("74767 官方主侧栏合同 open=$openBound close=$closeBound")
    }

    /** Newer APKs: use the discovered concrete wrapper and its existing engine
     * field. No guessed boolean setter, lazy getter, or Surface reparenting. */
    @Synchronized private fun installDynamicPause(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,version:String?) {
        if(dynamicPauseBound)return
        val c=NativeHostContractResolver.resolve(loader)
        if(c==null) {
            log("新版持续播放: version=$version 原生包装器未验证，保留通用引擎生命周期保护")
            return
        }
        val pause=runCatching {
            c.wrapper.getMethod("pause").apply {
                require(returnType==Void.TYPE && parameterCount==0 &&
                    !java.lang.reflect.Modifier.isStatic(modifiers) &&
                    !java.lang.reflect.Modifier.isAbstract(modifiers) && !isBridge && !isSynthetic)
            }
        }.getOrNull()
        if(pause==null) {
            log("新版持续播放: 未验证 pause()，保留通用引擎生命周期保护")
            return
        }
        val surfaceContract=NativeSurfaceFlagContract.resolveForContinuity(loader)?.takeIf { it.owner==c.wrapper }?.let {
            Contract(c.engineRead(),it.setter,it.flag,it::canRoundTrip)
        }
        val bound=audit.attempt("continuity-dynamic-wrapper-pause",pause.toGenericString()) {
            NativeHookRegistrar.install(module,pause,"xh_continuity_dynamic_wrapper_pause",Hooker { chain ->
                    val obj=chain.thisObject
                    val engine=if(enabled && onMain() && obj!=null && c.wrapper.isInstance(obj))
                        runCatching { c.engine.get(obj) }.getOrNull() else null
                    if(engine!=null && NativePlaybackSession.engine()===engine && obj!=null)
                        wrapperRef=WeakReference(obj)
                    val protect=engine!=null && NativePlaybackSession.engine()===engine &&
                        FeatureFaultGuard.test("continuity-dynamic-wrapper-pause") {
                            PlaybackCoordinator.protectPause(obj,PlaybackCoordinator.PauseLayer.WRAPPER,engine)
                        }
                    if(protect) {
                        LogUtil.incr("continuityWrapperPause")
                        held?.takeIf { it.engine===engine }?.let {
                            safely("dynamic-wrapper-lease") { bindWrapper(it,obj) }
                            observePresentation(it)
                        }
                        null
                    }else chain.proceed()
                })
        }
        dynamicPauseBound=bound
        if(bound && surfaceContract!=null)contract=surfaceContract
        log("新版持续播放: version=$version wrapper="+c.wrapper.name+" pauseHook=$bound surfaceLease="+(contract!=null))
        // The named fragment is stable across versions. Obfuscated callbacks
        // below are used only for the APK whose actual DEX calls were audited.
        if(!NativeRuntimeProfile.modern(loader))return
        val feed=Class.forName("com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl",false,loader)
        val series=Class.forName(NativeHookContract.FRAGMENT,false,loader)
        fun visibility(type:Class<*>,name:String,route:String,opening:Boolean,drawer:Boolean=false) {
            val m=runCatching {
                type.getDeclaredMethod(name).apply {
                    require(returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
                }
            }.getOrNull() ?: return
            audit.attempt(route,m.toGenericString()) {
                NativeHookRegistrar.install(module,m,route,Hooker { chain ->
                        val a=NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                        val can=enabled && onMain() && a!=null && !userLeaving &&
                            NativePlaybackSession.currentFor(a)!=null
                        if(!can || a==null)chain.proceed()
                        else if(opening) {
                            UiWorkBudget.navigation(route)
                            safely(route) {
                                if(drawer) {
                                    openDrawer(a,currentEngine(a))
                                }
                                begin(a,if(drawer)"feed-drawer" else route)
                            }
                            val scoped=held?.owner===a
                            if(scoped)invisibleDepth++
                            try { chain.proceed() } finally {
                                if(scoped)invisibleDepth--
                                if(type===feed && !drawer)PlayerVisibilityController.feedSelected(a,false)
                                PlayerVisibilityController.wake()
                            }
                        }else {
                            val result=chain.proceed()
                            if(drawer)clearDrawer()
                            else if(type===series)clearDetail()
                            if(type===feed && !drawer)PlayerVisibilityController.feedSelected(a,true)
                            PlayerVisibilityController.wake()
                            result
                        }
                    })
            }
        }
        visibility(feed,"b1","continuity-feed-invisible-74767",true)
        visibility(feed,"M1","continuity-feed-visible-74767",false)
        // gg writes true to the drawer state; S4 writes false.
        visibility(feed,"gg","continuity-feed-drawer-open-74767",true,true)
        visibility(feed,"S4","continuity-feed-drawer-close-74767",false,true)
        visibility(series,"onInvisible","continuity-series-invisible-74767",true)
        visibility(series,"onVisible","continuity-series-visible-74767",false)
        // The actual outer pager selected callback updates the page key and
        // is independent of the inner episode pager/fragment visibility.
        runCatching {
            val listener=requireNotNull(NativeSeriesPageContract.resolveListener(loader))
            val pages=listener.pages
            val parent=listener.presenter
            fun ownerOf(presenter:Any):Activity?=
                (NativeMetadataAccess.call(presenter,"getActivity") as? Activity)
                    ?.takeIf { pages.presenter.get(it)===presenter }
            val method=listener.selected
            audit.attempt("visibility-outer-series-selected",method.toGenericString()) {
                NativeHookRegistrar.install(module,method,"xh_visibility_outer_series_selected",Hooker { chain ->
                        if(onMain())safely("outer-page-return-before") {
                            val presenter=parent.get(chain.thisObject) ?: return@safely
                            val index=chain.getArg(0) as? Int ?: return@safely
                            if(NativeSeriesPageContract.selected(pages,presenter,index)!="page_series")return@safely
                            val owner=ownerOf(presenter) ?: return@safely
                            returnSeriesPresentation(owner)
                        }
                        val result=chain.proceed()
                        if(onMain())safely("outer-page-selected") {
                            UiWorkBudget.navigation("series-outer-page")
                            val actual=parent.get(chain.thisObject)?.let(::ownerOf)
                            if(actual!=null)when(PageMiniPresentation.selectedPage(actual)) {
                                "page_series_detail" -> begin(actual,"continuity-series-selected")
                                "page_series" -> returnSeriesPresentation(actual)
                            }
                            PlayerVisibilityController.wake()
                        }
                        result
                    })
            }
        }.onFailure { LogUtil.warn("全集外层页可见性观察不可用 "+it.javaClass.simpleName) }
    }

    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                front: () -> Activity?) {
        if (pkg != TargetNames.CN_PACKAGE) return
        if(!NativeRuntimeProfile.reference(loader)) {
            if(NativeRuntimeProfile.modern(loader))safely("modern-main-drawer-install") {
                installModernMainDrawer(module,loader,audit)
            }
            safely("dynamic-continuity-install") { installDynamicPause(module,loader,audit,version) }
            return
        }
        try {
            fun load(s: String) = Class.forName(s,false,loader)
            fun method(type: Class<*>, name: String, result: Class<*>, vararg args: Class<*>) =
                type.getDeclaredMethod(name,*args).apply { require(returnType == result); isAccessible = true }
            val core=ReferenceHostContract.resolve(loader)
            val w=core.wrapper
            val bool=Boolean::class.javaPrimitiveType!!
            val surface=requireNotNull(NativeSurfaceFlagContract.resolve(loader))
            require(surface.owner==w)
            val c=Contract(NativeHostContractResolver.engineRead(loader,core.engine),surface.setter,surface.flag)
            val feed = load("com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl")
            val series = load("j65.v1")
            val fragment = load(NativeHookContract.FRAGMENT)
            val seriesFragment = series.getDeclaredField("c").apply { require(type == fragment); isAccessible = true }
            fun hook(m: Method, name: String, block: (XposedInterface.Chain) -> Any?) =
                audit.attempt(name,m.toGenericString()) {
                    NativeHookRegistrar.install(module,m,name,Hooker { chain -> block(chain) })
                }
            val pause = hook(method(w,"pause",Void.TYPE),"continuity-wrapper-pause") { chain ->
                val obj = chain.thisObject
                val e = if (contract != null && PlaybackCoordinator.continuityRequested() && obj != null)
                    runCatching { c.engine.invoke(obj) }.getOrNull() else null
                // PauseArbitration asks the current session directly; no
                // navigation click or 2.5s window is required to arm protection.
                val decision = if (e != null)
                    PlaybackCoordinator.decidePause(obj,PlaybackCoordinator.PauseLayer.WRAPPER,e)
                    else PlaybackCoordinator.PauseDecision.ALLOW
                if (decision != PlaybackCoordinator.PauseDecision.ALLOW) {
                    if (decision == PlaybackCoordinator.PauseDecision.IN_APP)
                        held?.let {
                            safely("wrapper-pause-flag") { bindWrapper(it,obj) }
                            observePresentation(it)
                        }
                    LogUtil.incr("continuityWrapperPause")
                    null
                } else chain.proceed()
            }
            val resume = hook(method(w,"resume",Void.TYPE),"continuity-wrapper-resume") { chain ->
                val obj = chain.thisObject
                if (contract != null && enabled && obj != null && onMain()) safely("wrapper-resume") {
                    val e = c.engine.invoke(obj)
                    val a = front()
                    if (e != null && (NativePlaybackSession.engine() === e || currentEngine(a) === e)) {
                        wrapperRef = WeakReference(obj)
                        held?.takeIf { it.engine === e }?.let { bindWrapper(it,obj) }
                    }
                }
                chain.proceed()
            }
            fun invisible(m: Method, label: String, owner: (Any?) -> Activity?): Boolean =
                hook(m,label) { chain ->
                    val a = runCatching { owner(chain.thisObject) }.getOrNull()
                    val allowed = contract != null && enabled && onMain() && a != null &&
                        (a.hasWindowFocus() || SystemClock.uptimeMillis() <= internalUntil ||
                            foreground.get() === a && NativePlaybackSession.currentFor(a) != null) &&
                        !userLeaving && SystemClock.uptimeMillis() >= playerNavigationUntil
                    if (!allowed || a == null) chain.proceed()
                    else {
                        safely("invisible-begin") { begin(a,label) }
                        invisibleDepth++
                        try { chain.proceed() } finally { invisibleDepth-- }
                    }
                }
            // Verified in classes4.dex: df() sets v=true and dispatches
            // k0(1,"feed_tab_drawer") / cx4.o(true); E4() reverses both.
            // Preserve native UI and protect only the playing engine during
            // the drawer event and its synchronous downstream callbacks.
            val drawerOpen = hook(method(feed,"df",Void.TYPE),"continuity-feed-drawer-open") { chain ->
                val a = NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                val e = currentEngine(a)
                val allowed = contract != null && enabled && onMain() && a != null &&
                    a.hasWindowFocus() && e != null && NativePlaybackSession.playing(e) &&
                    PlaybackCoordinator.permitsAutomaticPlayback() && !AudioFocusCoordinator.blocksPauseProtection()
                if (!allowed || a == null || e == null) chain.proceed()
                else {
                    openDrawer(a,e)
                    safely("drawer-open") { begin(a,"feed-drawer") }
                    log("刷剧原生侧栏展开 df，保护当前播放会话")
                    LogUtil.incr("continuityFeedDrawerOpen")
                    invisibleDepth++
                    try { chain.proceed() } finally { invisibleDepth-- }
                }
            }
            val drawerClose = hook(method(feed,"E4",Void.TYPE),"continuity-feed-drawer-close") { chain ->
                val a = NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                val selected = onMain() && a != null && navigationEvidence.drawerOwner() === a
                if (selected) invisibleDepth++
                try { chain.proceed() } finally {
                    if (selected) {
                        invisibleDepth--
                        clearDrawer()
                        PageMiniPresentation.returnedToPlayer(a)
                        InAppAudioBar.returnedToPlayer(a)
                        if (held?.owner === a && held?.reason == "feed-drawer") clear("drawer-closed")
                        log("刷剧原生侧栏关闭 E4")
                    }
                }
            }
            // Actual device stack (222040): sw3.f.onDrawerOpened -> r -> adapter.a.q.
            // classes15.dex sw3.f.a is its Activity, h is the native resume-on-close flag.
            try {
                val drawer = load("sw3.f")
                val owner = drawer.getDeclaredField("a").apply { require(type == Activity::class.java); isAccessible = true }
                val resumeFlag = drawer.getDeclaredField("h").apply { require(type == bool); isAccessible = true }
                val opened = hook(method(drawer,"onDrawerOpened",Void.TYPE,android.view.View::class.java),
                    "continuity-main-drawer-open") { chain ->
                    val obj = chain.thisObject
                    val a = runCatching { owner.get(obj) as? Activity }.getOrNull()
                    val e = currentEngine(a)
                    val can = contract != null && enabled && onMain() && a != null &&
                        NativeBusinessResolver.knownPage(a.javaClass) == NativeBusinessResolver.Page.FEED &&
                        e != null && NativePlaybackSession.playing(e) && !userLeaving &&
                        !AudioFocusCoordinator.blocksPauseProtection() && PlaybackCoordinator.permitsAutomaticPlayback()
                    if (!can || a == null || e == null) chain.proceed()
                    else {
                        openDrawer(a,e)
                        safely("actual-drawer-open") { begin(a,"native-main-drawer") }
                        invisibleDepth++
                        try {
                            val result = chain.proceed()
                            if (held?.engine === e && NativePlaybackSession.playing(e)) safely("drawer-resume-flag") {
                                // Native r sets h when requesting pause. We did not
                                // actually pause, so onDrawerClosed must not resume
                                // a later manual pause or audio interruption.
                                resumeFlag.setBoolean(obj,false)
                                LogUtil.incr("continuityActualDrawerProtected")
                                log("官方主侧栏已保护 sw3.f.onDrawerOpened")
                            }
                            result
                        } finally { invisibleDepth-- }
                    }
                }
                val closed = hook(method(drawer,"onDrawerClosed",Void.TYPE,android.view.View::class.java),
                    "continuity-main-drawer-close") { chain ->
                    val a = runCatching { owner.get(chain.thisObject) as? Activity }.getOrNull()
                    try { chain.proceed() } finally {
                        if (a != null && navigationEvidence.drawerOwner() === a) {
                            clearDrawer()
                            PageMiniPresentation.returnedToPlayer(a)
                        InAppAudioBar.returnedToPlayer(a)
                            if (held?.owner === a && held?.reason == "native-main-drawer") clear("main-drawer-closed")
                        }
                    }
                }
                log("官方主侧栏合同 open=$opened close=$closed")
            } catch (e: Throwable) { LogUtil.error("官方主侧栏合同失败",e) }
            // Detail is an internal pager/fragment, not necessarily a new Activity.
            // Arm the same engine before the official fragment dispatches invisible.
            try {
                val sf = invisible(method(fragment,"onInvisible",Void.TYPE),"continuity-series-fragment-invisible") {
                    NativeMetadataAccess.call(it,"getActivity") as? Activity
                }
                val sv = hook(method(fragment,"onVisible",Void.TYPE),"continuity-series-fragment-visible") { chain ->
                    val a = NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                    val result = chain.proceed()
                    if (navigationEvidence.detailOwner() === chain.thisObject) clearDetail()
                    if (a != null) {
                        PageMiniPresentation.returnedToPlayer(a)
                        InAppAudioBar.returnedToPlayer(a)
                    }
                    if (a != null && held?.owner === a &&
                        held?.reason?.startsWith("continuity-series") == true) clear("series-fragment-visible")
                    result
                }
                // nt4.b1's outer ViewPager only invokes the series T0 in the
                // detail branch. The callback is asynchronous, after onInvisible
                // returns. Arm before T0 even if visibility did not fire again.
                val scroll = hook(method(fragment,"T0",Void.TYPE),"continuity-series-detail-pager-pause") { chain ->
                    val obj = chain.thisObject
                    val a = NativeMetadataAccess.call(obj,"getActivity") as? Activity
                    val engine = currentEngine(a)
                    val fromDetailPager = Thread.currentThread().stackTrace.any {
                        it.className == NativeFamilyContract.reference.page.outer && it.methodName == "onPageScrollStateChanged"
                    }
                    val eligible = contract != null && enabled && onMain() && obj != null &&
                        a != null && engine != null && NativePlaybackSession.playing(engine) &&
                        NativeBusinessResolver.knownPage(a.javaClass) == NativeBusinessResolver.Page.SERIES &&
                        fromDetailPager && !userLeaving && !AudioFocusCoordinator.blocksPauseProtection() &&
                        PlaybackCoordinator.permitsAutomaticPlayback()
                    if (!eligible || a == null || engine == null || obj == null) chain.proceed()
                    else {
                        safely("series-detail-pager") { begin(a,"continuity-series-detail-pager") }
                        if (held?.engine === engine) {
                            navigationEvidence.openDetail(obj,engine)
                            invisibleDepth++
                            try {
                                LogUtil.incr("continuitySeriesDetailPager")
                                log("全集详情外层 ViewPager T0 暂停进入统一保护")
                                chain.proceed()
                            } finally { invisibleDepth-- }
                        } else chain.proceed()
                    }
                }
                // nt4.b1 is the *outer* series/detail pager, not the episode pager.
                // Its selected callback writes presenter.j; restore before the
                // native series view resumes so it never resumes into mini host.
                try {
                    val listener=requireNotNull(NativeSeriesPageContract.resolveListener(loader))
                    val pages=listener.pages
                    val presenter=pages.presenter.type
                    val context=load("g95.a")
                    val pf=listener.presenter
                    val cf=presenter.getDeclaredField("s").apply { require(type==context);isAccessible=true }
                    fun returnIfSeries(obj: Any?, index: Int?) {
                        if (!InAppMiniPlayer.displayEnabled || !onMain() || obj == null) return
                        safely("outer-pager-return") {
                            val pr = pf.get(obj) ?: return@safely
                            val a = NativeMetadataAccess.call(cf.get(pr),"getActivity") as? Activity ?: return@safely
                            if(NativeSeriesPageContract.selected(pages,pr,index)=="page_series")
                                returnSeriesPresentation(a)
                        }
                    }
                    val selected = hook(listener.selected,
                        "mini-series-outer-page-selected") { chain ->
                        returnIfSeries(chain.thisObject,chain.getArg(0) as? Int)
                        val result = chain.proceed()
                        returnIfSeries(chain.thisObject,chain.getArg(0) as? Int)
                        result
                    }
                    val idle = hook(listener.idle,
                        "mini-series-outer-page-idle") { chain ->
                        val result = chain.proceed()
                        if (chain.getArg(0) == 0) returnIfSeries(chain.thisObject,null)
                        result
                    }
                    log("全集小窗原生分页归还合同 selected=$selected idle=$idle")
                } catch (e: Throwable) { LogUtil.error("全集小窗分页归还合同失败",e) }
                log("全集内部 Fragment 可见性合同 invisible=$sf visible=$sv detailPager=$scroll")
            } catch (e: Throwable) { LogUtil.error("全集内部 Fragment 可见性合同失败",e) }
            val f = invisible(method(feed,"U0",Void.TYPE),"continuity-feed-invisible") {
                NativeMetadataAccess.call(it,"getActivity") as? Activity
            }
            val s = invisible(method(series,"a",Void.TYPE),"continuity-series-invisible") {
                it?.let { o -> NativeMetadataAccess.call(seriesFragment.get(o),"getActivity") as? Activity }
            }
            // Observe original wrapper identity even when the current episode
            // begins before NativePlaybackSession confirms its first frame.
            val i = hook(core.engine,"continuity-wrapper-identity") { chain ->
                val result = chain.proceed()
                if (contract != null && enabled && onMain() && result != null &&
                    result === NativePlaybackSession.engine() && chain.thisObject != null)
                    wrapperRef = WeakReference(chain.thisObject)
                result
            }
            if (pause && resume && f && s && i) {
                contract = c
                log("官方无 Surface 及页面不可见合同已绑定 drawer=" + (drawerOpen && drawerClose))
            } else log("原生合同不完整，仅保留通用暂停保护")
        } catch (e: Throwable) { LogUtil.error("持续播放 V2 原生合同绑定失败",e) }
    }
}
