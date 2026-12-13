package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method

private typealias Contract=NativeSeriesExitContract.Binding

/**
 * Audited native series exit backend (7.4.2.32 and 7.4.7.67). Use the official shared-player
 * exit -> continuous player manager, then bind its renderer to a fresh in-app
 * FrameLayout. No WindowManager overlay, PiP, new decoder, or release blocking.
 */
internal object NativeSeriesMiniBridge {
    private const val SERIES = NativeHookContract.SERIES
    private const val SHARE = "key_enable_share_player_when_exit"
    private const val AUDIO = "key_exit_with_audio_player"
    private val main = Handler(Looper.getMainLooper())
    private val audioConfirmation=EpochTaskGroup(main)
    private val episodeVerification=EpochTaskGroup(main)
    private val noHostTimeout=EpochTaskGroup(main)
    private val returnTimeout=EpochTaskGroup(main)
    private val returnOwnerTimeout=EpochTaskGroup(main)
    private fun cancelReturnTasks() { returnTimeout.cancel();returnOwnerTimeout.cancel() }
    private fun cancelLeaseTasks() {
        audioConfirmation.cancel();noHostTimeout.cancel();episodeVerification.cancel()
        active?.episodeNavigation?.reset()
        cancelReturnTasks()
    }
    private fun beginReturn(a:Active) {
        cancelReturnTasks()
        episodeVerification.cancel()
        a.episodeNavigation.reset()
        a.presentation.beginReturn()
    }
    private fun finishReturn(a:Active,failed:Boolean=false,resetDismissal:Boolean=false) {
        cancelReturnTasks()
        a.presentation.completeReturn(failed,resetDismissal)
    }
    private fun dismiss(a:Active) {
        a.presentation.dismiss()
    }
    private data class Exit(val owner: Activity, val engine: Any, val audioOnly: Boolean,
        val generation:Long=NativePlaybackSession.generation(),val videoId:String?=NativePlaybackSession.videoId(engine)) {
        fun current():Boolean=NativePlaybackSession.matches(engine,engine,videoId,generation) &&
            NativePlaybackSession.ownsForRetirement(owner,engine)
    }
    private data class Active(val task: Int, val packageName: String, val seriesClass: Class<*>,
        val seriesId: String?, val queueVids: Set<String>, val initialWrapper: Any, val initialEngine: Any, val audioOnly: Boolean,
        var advanceDepth:Int=0, var display: WeakReference<Activity> = WeakReference<Activity>(null),
        var feedTakeover:Boolean=false, val mountEpoch: PresentationTaskScope = PresentationTaskScope(),
        val presentation:VideoPresentationCoordinator.Cycle = VideoPresentationCoordinator.Cycle()) {
        val hosts=ManagerHostLeaseCore<FrameLayout,NativeVideoHostBridge.Snapshot>(initialWrapper,initialEngine)
        val retirement=ManagerRetirementCore()
        val episodeNavigation=EpisodeNavigationTransaction<AudioEpisodeRequest>(EpisodeNavigationTransaction.sharedGate)
        val wrapper get()=hosts.owner.wrapper
        val engine get()=hosts.owner.engine
        val hiddenHost get()=hosts.baseline?.host
        val hiddenSnapshot get()=hosts.baseline?.snapshot
        val visibleHost get()=hosts.visible?.host
        val returning get()=presentation.returning
        val dismissed get()=presentation.userDismissed
        val advancing get()=advanceDepth>0
    }
    @Volatile private var contract: Contract? = null
    fun bindingReady()=contract!=null && (previousEpisodeReady || contract?.previous==null)
    private var installing:Contract?=null
    private var previousEpisodeReady=false
    private var exit: Exit? = null
    private var phScope: Any? = null
    @Volatile private var active: Active? = null
    private var foreground = WeakReference<Activity>(null)
    private var publisher: ((Any,String,Activity?) -> Unit)? = null
    private fun enabledFor(a: Active) = InAppPlaybackContinuity.enabled
    fun onModeChanged() {
        val a = active ?: return
        if (!enabledFor(a)) close("mode-disabled")
        else if (!InAppMiniPlayer.displayEnabled) hideDisplay("audio-mode")
        else if (!a.dismissed) foreground.get()?.let { onResumed(it) }
    }
    fun minimizeDisplay() {
        val a=active ?: return
        dismiss(a)
        if(hideDisplay("user-close"))InAppAudioBar.fallback(null,a.engine,"manager-user-minimize",force=true)
    }
    fun dismissDisplay() {
        active?.let(::dismiss)
        hideDisplay("user-close")
    }
    /** Observe the manager's exact live pair and host. Never capture a
     * module mini host as the baseline of a different native decoder. */
    private fun reconcileHosts(c:Contract,a:Active,w:Any,actual:Any):Boolean {
        if(active!==a || wrapper(c)!==w || engine(c,w)!==actual ||
            !matchesModel(c,a,currentModel(c)))return false
        val observation=c.host.observe(w) as? NativeHostRead.Observation.Known ?: return false
        val host=observation.value as? FrameLayout
        if(observation.value!=null && host==null)return false
        val visible=a.hosts.visible
        val previousStillBound=visible?.let {
            !NativeHostOwnership.mayDetach(c.host,c.engine,it.owner.wrapper,it.host)
        } ?: false
        val change=a.hosts.observe(w,actual,host,previousStillBound,host?.let(InAppMiniPlayer::isMiniHost)==true)
        if(change.ownerChanged || change.detached!=null) {
            a.mountEpoch.invalidate()
            visible?.let { NativeVideoHostBridge.cancelVerification(it.owner.engine) }
        }
        change.detached?.let { InAppMiniPlayer.unmountTransferred(it.owner.engine,a,it.host) }
        if(!change.usable) {
            FeatureTrace.route("series-mini-host-ownership",FeatureTrace.Stage.BLOCKED,"no verified native baseline")
            return false
        }
        if(a.hosts.baseline?.snapshot==null && host!=null && a.visibleHost==null && InAppMiniPlayer.displayEnabled)
            a.hosts.capture(w,actual,host,NativeVideoHostBridge.snapshot(w,actual,host))
        return true
    }
    fun hideDisplay(reason:String):Boolean {
        val a=active ?: return true
        val c=contract ?: return false
        a.mountEpoch.next()
        if(a.hosts.mountPending())return false
        val visible=a.hosts.visible ?: return true
        var restored=false
        guarded("hide-display") {
            val w=wrapper(c)
            val actual=engine(c,w)
            if(w!=null && actual!=null && matchesModel(c,a,currentModel(c))) {
                reconcileHosts(c,a,w,actual)
                if(a.hosts.visible==null) { restored=true;return@guarded }
            }
            val lease=a.hosts.visible?.takeIf { it===visible } ?: return@guarded
            val baseline=a.hosts.baseline
            // Only a verified, matching owner can restore its native host.
            // Do not detach a still-live host simply because ownership changed.
            if(w==null || actual==null || w!==lease.owner.wrapper || actual!==lease.owner.engine ||
                !matchesModel(c,a,currentModel(c)) ||
                baseline==null || !a.hosts.owns(baseline.owner) || baseline.snapshot==null ||
                c.host.invoke(w)!==lease.host) {
                val detached=NativeHostOwnership.mayDetach(c.host,c.engine,lease.owner.wrapper,lease.host)
                if(detached && (w==null || NativeHostOwnership.mayDetach(c.host,c.engine,w,lease.host))) {
                    restored=a.hosts.clearVisible(lease)
                }
                return@guarded
            }
            fun stillOwnsHost()=active===a && a.hosts.visible===lease && wrapper(c)===w &&
                engine(c,w)===actual && c.host.invoke(w)===lease.host && matchesModel(c,a,currentModel(c))
            if(restoreManagerHost(c,w,actual,lease.host,baseline.snapshot,::stillOwnsHost))
                restored=a.hosts.clearVisible(lease)
        }
        if(restored) {
            InAppMiniPlayer.unmountTransferred(visible.owner.engine,a,visible.host)
            if(active!==a || a.hosts.visible!=null)return false
            a.display.clear()
            if(!a.returning && reason !in setOf("user-close","host-bind-failed","surface-unavailable"))
                a.presentation.normal()
            log("小窗退回原生音频宿主 reason=$reason")
        } else log("小窗宿主恢复未确认 reason=$reason")
        return restored
    }
    /** Both terminal retirement and mount rollback use one serialized native
     * manager transaction. A successful bind alone is not detach evidence. */
    private fun restoreManagerHost(c:Contract,w:Any,actual:Any,host:FrameLayout,
                                   snapshot:NativeVideoHostBridge.Snapshot,current:()->Boolean):Boolean =
        VideoRenderController.restore(w,actual,host,snapshot,current=current,prepare={
            c.withoutSurface.invoke(w,true)
            if(!current())false else {
                c.audioMode.invoke(w,true)
                current()
            }
        },detached={
            NativeHostOwnership.mayDetach(c.host,c.engine,w,host) &&
                (wrapper(c)?.let { NativeHostOwnership.mayDetach(c.host,c.engine,it,host) } ?: true)
        })
    fun managerEngine(): Any? {
        val a = active ?: return null
        if(a.retirement.requested)return null
        val c = contract ?: return null
        return runCatching {
            if (owns(c,a) && matchesModel(c,a,currentModel(c)))
                engine(c,a.wrapper)?.takeIf { NativeMetadataAccess.call(it,"isReleased") != true }
            else null
        }.getOrNull()
    }
    fun audioOwned(engine: Any?) = engine != null && active?.audioOnly == true && managerEngine() === engine
    fun audioBarEngine(activity:Activity):Any? {
        val a=active ?: return null
        if(!a.audioOnly || a.returning || a.feedTakeover ||
            a.task!=activity.taskId || a.packageName!=activity.packageName ||
            activity.javaClass.name==SERIES) return null
        return managerEngine()
    }
    fun audioBarInfo(engine:Any):FullSeriesMediaInfo.Info {
        val a=active ?: return FullSeriesMediaInfo.Info()
        val c=contract ?: return FullSeriesMediaInfo.Info()
        if(managerEngine()!==engine) return FullSeriesMediaInfo.Info()
        val model=currentModel(c)
        if(!matchesModel(c,a,model)) return FullSeriesMediaInfo.Info()
        return FullSeriesMediaInfo.infoForVideoData(model)
    }

    /** Adapter restore can take the original engine back from native audio.
     * Never release that engine; drop our bookkeeping only after native
     * manager no longer holds its original wrapper. */
    fun onSharedAdapterReturn(candidate: Any): Boolean {
        val a = active ?: return true
        if (a.engine !== candidate) return true
        val c = contract ?: return false
        return runCatching {
            if (engine(c,wrapper(c)) === candidate) false
            else { forget("official-adapter-return"); true }
        }.getOrDefault(false)
    }

    /** Returning from the series page must not automatically start a second
     * feed video over the retained native audio queue. Scope this to the
     * native feed visibility/lifecycle callback, not every play on home. */
    /** Called only by the verified bottom-tab user navigation path.
     * Do not treat automatic Activity resume as a user request. */
    fun onExplicitHome(activity:Activity) {
        val a=active ?: return
        val c=contract ?: return
        if(!onMain() || activity.javaClass.name!=NativeHookContract.MAIN ||
            a.task!=activity.taskId || a.packageName!=activity.packageName) return
        guarded("explicit-home") {
            if(!owns(c,a) || engine(c,a.wrapper)!==a.engine ||
                !matchesModel(c,a,currentModel(c))) return@guarded
            a.feedTakeover=true
            a.mountEpoch.invalidate()
            // Restore hidden host before release; if restoration fails do
            // not retry mini mounting over the explicit feed navigation.
            val restored=hideDisplay("explicit-home")
            log("用户主动选择首页，结束全集小窗 restored=$restored")
            close("explicit-home-feed-takeover")
        }
    }
    fun blocksAutomaticFeedStart(candidate: Any?, activity: Activity?): Boolean {
        if (!InAppPlaybackContinuity.enabled || candidate == null || activity == null ||
            NativeBusinessResolver.knownPage(activity.javaClass) != NativeBusinessResolver.Page.FEED) return false
        val a = active ?: return false
        if (!a.audioOnly || a.feedTakeover || a.task != activity.taskId || a.packageName != activity.packageName) return false
        val manager = managerEngine() ?: return false
        if (candidate === manager || !NativePlaybackSession.playing(manager)) return false
        val stack = Thread.currentThread().stackTrace
        if (stack.any { it.methodName in setOf("onClick","performClick","onSingleTapUp","onSingleTapConfirmed",
                "onTouch","onTouchEvent","onLongPress","onPageSelected","onPageScrollStateChanged") }) return false
        val automatic = stack.any {
            (it.className.startsWith("com.dragon.read.") || it.className.startsWith("androidx.")) &&
                it.methodName in setOf("onVisible","onResume","onActivityVisibilityChange","onHiddenChanged",
                    "setUserVisibleHint","onLifeCycleOnResume","onContextVisible")
        }
        if (automatic) {
            LogUtil.incr("seriesAudioFeedAutoStartBlocked")
            log("保留全集音频会话，拦截首页自动生命周期播放")
        }
        return automatic
    }
    fun managerTransport(expected:Any,play:Boolean):Boolean {
        val a=active ?: return false
        val c=contract ?: return false
        if(!a.audioOnly || managerEngine()!==expected)return false
        return runCatching {
            val receiver=c.manager
            if(active!==a || a.retirement.requested || managerEngine()!==expected || c.manager!==receiver)
                return@runCatching false
            (if(play)c.resume else c.pause).invoke(receiver)
            true
        }.getOrDefault(false)
    }
    private fun episodeMethod(c:Contract,direction:Int):Method?=when(direction) {
        1->c.next
        -1->c.previous
        else->null
    }
    private class AudioQueue(val seriesId:String?,val index:Int,val ids:List<String?>,
        private val queue:List<*>,private val model:Any,private val wrapper:Any) {
        fun same(other:AudioQueue?)=other!=null && queue===other.queue && model===other.model &&
            wrapper===other.wrapper && seriesId==other.seriesId && index==other.index && ids==other.ids
    }
    private class AudioEpisodeRequest(val destination:EpisodeNavigationTransaction.Destination) {
        val progress=EpisodeNavigationTransaction.Progress()
    }
    private fun audioQueue(c:Contract,a:Active):AudioQueue? {
        val w=wrapper(c) ?: return null
        if(w!==a.wrapper || engine(c,w)!==a.engine)return null
        val model=currentModel(c) ?: return null
        if(!matchesModel(c,a,model))return null
        val vid=id(c.vid,model) ?: return null
        val raw=c.queue.get(null) as? List<*> ?: return null
        val index=c.position.getInt(null)
        if(raw.size>5000 || index !in raw.indices)return null
        val queue=raw.map { id(c.vid,it) }
        if(queue[index]!=vid || queue.indexOf(vid)!=index || queue.lastIndexOf(vid)!=index)return null
        if(active!==a || wrapper(c)!==w || engine(c,w)!==a.engine || c.queue.get(null)!==raw ||
            currentModel(c)!==model || c.position.getInt(null)!=index || raw.size!=queue.size ||
            id(c.vid,raw.getOrNull(index))!=vid)return null
        return AudioQueue(seriesId(c,model) ?: a.seriesId,index,queue,raw,model,w)
    }
    private fun destination(c:Contract,a:Active,queue:AudioQueue,direction:Int):EpisodeNavigationTransaction.Destination? {
        if(episodeMethod(c,direction)==null || direction==-1 && !previousEpisodeReady)return null
        val index=queue.index+direction
        val id=queue.ids.getOrNull(index) ?: return null
        if(id !in a.queueVids || queue.ids.indexOf(id)!=index || queue.ids.lastIndexOf(id)!=index)return null
        return EpisodeNavigationTransaction.Destination(queue.seriesId,index,id)
    }
    private fun audioNavigationAvailable(a:Active,engine:Any?):Boolean =
        onMain() && engine!=null && a.audioOnly && !a.returning && !a.advancing &&
            !EpisodeNavigationTransaction.busy() && managerEngine()===engine &&
            !AudioFocusCoordinator.blocksEpisodeNavigation() && PlaybackCoordinator.permitsAutomaticPlayback()

    fun audioEpisodeControls(engine:Any?):EpisodeNavigator.Controls {
        val a=active ?: return EpisodeNavigator.Controls()
        val c=contract ?: return EpisodeNavigator.Controls()
        if(!audioNavigationAvailable(a,engine))return EpisodeNavigator.Controls()
        return runCatching {
            val queue=audioQueue(c,a) ?: return@runCatching EpisodeNavigator.Controls()
            EpisodeNavigator.Controls(destination(c,a,queue,-1)!=null,destination(c,a,queue,1)!=null)
        }.getOrDefault(EpisodeNavigator.Controls())
    }
    fun navigateAudioEpisode(direction:Int,expected:Any?):Boolean {
        val a=active ?: return false
        val c=contract ?: return false
        if(!audioNavigationAvailable(a,expected))return false
        val m=episodeMethod(c,direction) ?: return false
        val queue=runCatching { audioQueue(c,a) }.getOrNull() ?: return false
        val target=destination(c,a,queue,direction) ?: return false
        if(active!==a || !audioNavigationAvailable(a,expected) ||
            !queue.same(runCatching { audioQueue(c,a) }.getOrNull()))return false
        val request=AudioEpisodeRequest(target)
        if(!a.episodeNavigation.begin(request))return false
        return runCatching {
            val receiver=c.manager
            // Recheck the exact native cursor/queue at the command boundary.
            if(active!==a || managerEngine()!==expected || !queue.same(audioQueue(c,a)) || c.manager!==receiver) {
                a.episodeNavigation.finish(request)
                return@runCatching false
            }
            m.invoke(receiver)
            if(active===a)a.episodeNavigation.verify(episodeVerification,request,immediate=true) { last->
                checkAudioEpisode(a,c,request,last)
            }
            true
        }.onFailure {
            a.episodeNavigation.finish(request)
            LogUtil.warn("原生音频切集失败 direction=$direction "+it.javaClass.simpleName)
        }.getOrDefault(false)
    }
    private fun checkAudioEpisode(a:Active,c:Contract,request:AudioEpisodeRequest,last:Boolean) {
        if(active!==a || a.episodeNavigation.current()!==request)return
        val confirmed=runCatching {
            val live=managerEngine() ?: return@runCatching false
            if(!NativePlaybackSession.playing(live))return@runCatching false
            val queue=audioQueue(c,a) ?: return@runCatching false
            val vid=queue.ids[queue.index] ?: return@runCatching false
            if(!request.destination.matches(queue.seriesId,queue.index,vid))return@runCatching false
            val wrapper=a.wrapper
            val engineVid=NativePlaybackSession.videoId(live)
            val generation=NativePlaybackSession.identity(live)?.generation
            val progress=PlaybackSdkContract.freshNavigationPosition(live) ?: return@runCatching false
            if(active!==a || a.episodeNavigation.current()!==request || managerEngine()!==live)return@runCatching false
            request.progress.observed(wrapper,live,engineVid,generation,progress)
        }.getOrDefault(false)
        if((confirmed || last) && a.episodeNavigation.finish(request)) {
            episodeVerification.cancel()
            LogUtil.incr(if(confirmed)"seriesMiniAudioEpisodeConfirmed" else "seriesMiniAudioEpisodeUnconfirmed")
            InAppAudioBar.refresh()
            SystemMediaBridge.onEpisodeNavigationSettled()
        }
    }
    fun nextAudioEpisode()=navigateAudioEpisode(1,managerEngine())
    private fun confirmAudio(a: Active, attempt: Int = 0) {
        if (!a.audioOnly) return
        audioConfirmation.cancel()
        audioConfirmation.postDelayed({
            if (active !== a || !enabledFor(a)) return@postDelayed
            val actual = managerEngine()
            if (actual != null && NativePlaybackSession.playing(actual)) {
                val c=contract ?: return@postDelayed
                val w=wrapper(c) ?: return@postDelayed
                reconcileHosts(c,a,w,actual)
                publisher?.let { NativePlaybackSession.confirmTransferred(actual,it) }
                log("官方音频接管确认，未创建小窗")
                InAppAudioBar.refresh()
            } else if (attempt < 5) confirmAudio(a,attempt+1)
            else log("官方音频接管尚未确认播放；不强制重播")
        }, if (attempt == 0) 0L else 350L)
    }
    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
    fun busy() = exit != null || active != null
    fun ownsEngine(engine: Any?) = engine != null && (active?.engine === engine || exit?.engine === engine)
    fun canDetachPageHost(host:FrameLayout):Boolean {
        val c=contract ?: return active==null
        return runCatching {
            val w=wrapper(c) ?: return@runCatching true
            NativeHostOwnership.mayDetach(c.host,c.engine,w,host)
        }.getOrDefault(false)
    }
    private fun nativeStillOwns(a:Active):Boolean? {
        val c=contract ?: return null
        return runCatching {
            val w=wrapper(c) ?: return@runCatching false
            if(w!==a.wrapper)return@runCatching false
            val observation=c.engine.observe(w) as? NativeHostRead.Observation.Known ?: return@runCatching null
            observation.value===a.engine
        }.getOrNull()
    }
    private fun alive(activity: Activity) = !activity.isDestroyed && !activity.isFinishing
    private fun wrapper(c: Contract): Any? = c.wrapper.get(null)
    private fun engine(c: Contract, w: Any?): Any? = w?.let { c.engine.invoke(it) }
    private fun currentModel(c: Contract): Any? = c.model.get(null)
    private fun id(field: Field, model: Any?): String? =
        model?.let { field.get(it) as? String }?.trim()?.takeIf { it.isNotBlank() && it != "null" && it != "0" }
    private fun seriesId(c: Contract, model: Any?): String? = id(c.seriesId,model) ?: id(c.episodesId,model)
    private fun queueVids(c: Contract): Set<String> =
        (c.queue.get(null) as? List<*>)?.take(5000)?.mapNotNull { id(c.vid,it) }?.toSet().orEmpty()
    private fun matchesModel(c: Contract, a: Active, model: Any?): Boolean {
        val vid = id(c.vid,model) ?: return false
        val sid = seriesId(c,model)
        // Do not depend on absent seriesId in a populated native queue.
        // Membership in the original verified native queue is independent
        // evidence; never accept conflicting known IDs.
        return (a.seriesId == null || sid == null || a.seriesId == sid) &&
            (vid in a.queueVids || a.seriesId != null && sid == a.seriesId)
    }
    private fun owns(c: Contract, a: Active) = wrapper(c) === a.wrapper
    private fun log(reason: String) { LogUtil.info("剧集应用内小窗: $reason") }
    private fun guarded(reason: String, action: () -> Unit) {
        try { action() } catch (e: Throwable) { LogUtil.error("剧集应用内小窗: $reason",e) }
    }
    @Synchronized fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                publish: (Any,String,Activity?) -> Unit) {
        publisher = publish
        if (pkg != TargetNames.CN_PACKAGE) return
        if(contract!=null && (previousEpisodeReady || contract?.previous==null))return
        // A partially registered candidate is immutable across retries; use
        // its exact physical members rather than a later alternative binding.
        val resolved=contract ?: installing ?: NativeSeriesExitContract.resolve(loader) ?: run {
            log("全集音频交接合同未识别 version=$version；保留通用页面播放保护")
            return
        }
        val registered=installing
        if(registered!=null && !registered.samePhysical(resolved)) {
            FeatureTrace.route("native-series-mini-contract",FeatureTrace.Stage.BLOCKED,"conflicting partial registration")
            return
        }
        val c=registered ?: resolved
        installing=c
        val modern=c.audioExtras
        try {
            val finish=c.finish
            val exitPrepare=c.prepare
            val fragmentContext=c.fragmentContext
            val launchContext=c.launchContext
            val launchBundle=c.launchBundle
            val extras=c.extras
            val ph=c.exit
            val eh=c.canExit
            fun modeEligible()=InAppPlaybackContinuity.enabled
            val next=c.next
            val release=c.release
            fun hook(m: Method, name: String, block: (XposedInterface.Chain) -> Any?): Boolean =
                audit.attempt(name,m.toGenericString()) {
                    NativeHookRegistrar.install(module,m,name,Hooker { chain -> block(chain) })
                }
            fun hookEpisode(m:Method,label:String)=hook(m,label) { chain ->
                    val a = active
                    val selected = contract != null && a != null && chain.thisObject === c.manager && onMain() &&
                        !a.returning && !a.retirement.requested && runCatching { owns(c,a) }.getOrDefault(false)
                    if (selected && a != null) a.advanceDepth++
                    try { chain.proceed() } finally {
                        if (selected && a != null && --a.advanceDepth==0) {
                            guarded("next") {
                                val w = wrapper(c)
                                val model = currentModel(c)
                                if (active === a && w != null && matchesModel(c,a,model)) {
                                    val new=engine(c,w)
                                    if(new!=null) {
                                        val usable=reconcileHosts(c,a,w,new)
                                        LogUtil.incr("seriesMiniNativeNext")
                                        if(a.audioOnly)confirmAudio(a)
                                        if(usable && (!a.audioOnly || InAppMiniPlayer.displayEnabled && !a.dismissed))
                                            scheduleMount(a,0)
                                    }
                                } else if (active === a) close("native-next-owner-lost")
                            }
                        }
                    }
            }
            // Gate all callbacks until the complete exit contract is installed.
            val hooks = listOf(
                hook(exitPrepare,"series-native-prepare-exit") { chain ->
                    val f = chain.thisObject
                    val owner = NativeMetadataAccess.call(f,"getActivity") as? Activity
                    val current = NativePlaybackSession.currentFor(owner)
                    if (owner != null) PageMiniPresentation.beforeNativeExit(owner)
                    val selected = contract != null && modeEligible() &&
                        onMain() && owner != null && alive(owner) && current != null &&
                        NativePlaybackSession.playing(current) && PlaybackCoordinator.permitsAutomaticPlayback() &&
                        !AudioFocusCoordinator.blocksPauseProtection() && active==null &&
                        (exit==null || exit?.let { it.owner===owner && it.engine===current && it.current() }==true) &&
                        SeriesExitContext.matches(owner,current,NativePlaybackSession.generation())
                    val bundle = if (selected && f != null) runCatching {
                        val adapterObject = c.adapter.invoke(f)
                        val w = c.handlerWrapper.get(c.handler.invoke(adapterObject))
                        val existing = wrapper(c)
                        val actual = engine(c,w)
                        val nativeBundle = launchBundle.get(launchContext.invoke(fragmentContext.get(f))) as? Bundle
                        log("vh 归属证据 adapterEngine=" + (actual === current) +
                            " managerOccupied=" + (existing != null) +
                            " managerSameEngine=" + (existing != null && engine(c,existing) === current) +
                            " bundle=" + (nativeBundle != null))
                        if (actual !== current || existing != null) null else nativeBundle
                    }.getOrNull() else null
                    if (bundle == null) {
                        if (contract != null && modeEligible() && owner != null)
                            log("全集 vh 未进入共享准备 selected=$selected current=" + (current != null) +
                                " playing=" + NativePlaybackSession.playing(current) + " busy=" + busy())
                        chain.proceed()
                    } else {
                        val hadShare = bundle.containsKey(SHARE)
                        val oldShare = bundle.getBoolean(SHARE,false)
                        val hadAudio = bundle.containsKey(AUDIO)
                        val oldAudio = bundle.getBoolean(AUDIO,false)
                        bundle.putBoolean(SHARE,true)
                        bundle.putBoolean(AUDIO,true)
                        LogUtil.incr("seriesNativeExitPrepare")
                        log("全集 vh: 在原生 T0 暂停前选择官方共享退出路径")
                        try { chain.proceed() } finally {
                            if (hadShare) bundle.putBoolean(SHARE,oldShare) else bundle.remove(SHARE)
                            if (hadAudio) bundle.putBoolean(AUDIO,oldAudio) else bundle.remove(AUDIO)
                        }
                    }
                },
                hook(extras,"series-mini-exit-extras") { chain ->
                    val result = chain.proceed()
                    val e = exit
                    if (contract == null || e == null || chain.thisObject !== e.owner || !onMain() ||
                        !e.current() || result !is Bundle) result
                    else Bundle(result).apply { putBoolean(SHARE,true); if(modern)putBoolean(AUDIO,true) }
                },
                hook(eh,"series-mini-exit-mode") { chain ->
                    if (contract != null && onMain() && exit?.current()==true &&
                        phScope != null && chain.thisObject === phScope) true
                    else chain.proceed()
                },
                hook(ph,"series-mini-native-transfer") { chain ->
                    val e = exit
                    val f = chain.thisObject
                    val valid = contract != null && e != null && f != null && onMain() && e.current() && runCatching {
                        val owner = NativeMetadataAccess.call(f,"getActivity")
                        val adapterObject = c.adapter.invoke(f) ?: return@runCatching false
                        val playerHandler = c.handler.invoke(adapterObject) ?: return@runCatching false
                        val w = c.handlerWrapper.get(playerHandler) ?: return@runCatching false
                        owner === e.owner && wrapper(c) == null && engine(c,w) === e.engine &&
                            NativePlaybackSession.playing(e.engine)
                    }.getOrDefault(false)
                    if (!valid || e == null || f == null) {
                        if (e != null) log("ph 交接前置条件未通过")
                        chain.proceed()
                    } else {
                        val previousScope=phScope
                        phScope = f
                        val result = try { chain.proceed() } finally { phScope = previousScope }
                        guarded("verify-native-transfer") {
                            val w = wrapper(c)
                            val model = currentModel(c)
                            val sid = seriesId(c,model)
                            val vid = id(c.vid,model)
                            val nativeQueue = queueVids(c)
                            val actual = engine(c,w)
                            val expectedVid = NativePlaybackSession.videoId(e.engine)
                            val identityMatches = vid != null && (expectedVid == null || expectedVid == vid)
                            val queueMatches = vid != null && vid in nativeQueue
                            // Engine video IDs can be internal SDK identifiers.
                            // The original ph already moved the exact wrapper;
                            // native business VID in its queue is stronger evidence.
                            val nativeIdentity = vid != null && (queueMatches || identityMatches && sid != null)
                            log("ph 交接证据 wrapper=" + (w != null) + " sameEngine=" + (actual === e.engine) +
                                " modelVid=" + (vid != null) + " vidMatches=$identityMatches seriesId=" + (sid != null) +
                                " queueCount=" + nativeQueue.size + " queueMatches=$queueMatches")
                            if (w != null && actual === e.engine && nativeIdentity && active==null &&
                                NativePlaybackSession.matches(e.engine,e.engine,e.videoId,e.generation)) {
                                val a = Active(e.owner.taskId,e.owner.packageName,e.owner.javaClass,sid,nativeQueue,w,e.engine,e.audioOnly)
                                cancelLeaseTasks()
                                active = a
                                reconcileHosts(c,a,w,e.engine)
                                log("原生共享播放器交接成功 audioOnly=" + a.audioOnly)
                                LogUtil.incr("seriesMiniNativeTransfer")
                                if (a.audioOnly) {
                                    // ph already binds the official invisible host and sets I1/W.
                                    // Do not replace it with a video View or call overlay code.
                                    // Commit ownerless playback now if native state
                                    // already confirms it; don't wait for home autoplay.
                                    if (NativePlaybackSession.playing(e.engine))
                                        publisher?.let { NativePlaybackSession.confirmTransferred(e.engine,it) }
                                    confirmAudio(a)
                                } else noHostTimeout.postDelayed({
                                    if (active === a && a.display.get() == null) close("no-resumed-host")
                                },5000L)
                            } else log("原生共享交接未确认，保留官方退出")
                        }
                        result
                    }
                },
                hook(finish,"series-mini-finish") { chain ->
                    val owner = chain.thisObject as? Activity
                    if (owner != null) PageMiniPresentation.beforeNativeExit(owner)
                    val current = NativePlaybackSession.currentFor(owner)
                    val can = contract != null && modeEligible() && onMain() && owner != null &&
                        alive(owner) && !busy() && current != null &&
                        NativePlaybackSession.playing(current) && PlaybackCoordinator.permitsAutomaticPlayback() &&
                        !AudioFocusCoordinator.blocksPauseProtection() &&
                        runCatching { wrapper(c) == null }.getOrDefault(false)
                    if (!can || owner == null || current == null) chain.proceed()
                    else {
                        val candidate = Exit(owner,current,true)
                        // Use the same navigation transaction even when this
                        // hook is outermost in the native finish chain.
                        val nested=SeriesExitContext.finishing(owner)
                        val prior=SeriesExitContext.enterFinish(owner,current,candidate.generation)
                        if(!nested)FeatureFaultGuard.run("series-explicit-exit") {
                            InAppPlaybackContinuity.beforeExplicitSeriesExit(owner,current)
                            SystemMediaBridge.onSeriesExit(owner,current)
                        }
                        val previousExit=exit
                        exit = candidate
                        log("全集 finish: 尝试官方共享交接")
                        LogUtil.incr("seriesMiniExitRequested")
                        try { chain.proceed() } finally {
                            if(owner.isFinishing)SeriesExitContext.commitFinish(owner,current,candidate.generation)
                            SeriesExitContext.leave(prior)
                            if (exit === candidate) exit = previousExit
                        }
                    }
                },
                hookEpisode(next,"series-mini-native-next"),
                hook(release,"series-mini-native-release") { chain ->
                    val selected=active?.takeIf { contract===c && chain.thisObject===c.manager }
                    try { chain.proceed() } finally {
                        if(selected!=null)main.post {
                            guarded("native-release") {
                                if(active===selected && wrapper(c)==null)forget("native-release")
                                else if(active!==selected)FeatureTrace.route("seriesMiniNativeRelease",FeatureTrace.Stage.BLOCKED,"stale lease release ignored")
                            }
                        }
                    }
                }
            )
            // Previous is optional and separately verified; it must not disable
            // the entire audio handoff on older builds.
            val previous=episodeMethod(c,-1)?.let { hookEpisode(it,"series-mini-native-previous") }==true
            previousEpisodeReady=previous
            if (hooks.all { it }) { contract = c; log("$version 原生共享/音频合同已验证；单例延迟到实际退出时读取，modern=$modern") }
            else log("合同 Hook 不完整，关闭全集小窗实验功能")
        } catch (e: Throwable) { LogUtil.error("剧集应用内小窗合同绑定失败",e) }
    }

    fun onResumed(activity: Activity) {
        if (!onMain()) return
        val previous=foreground.get()
        foreground = WeakReference(activity)
        val a = active ?: return
        if(a.retirement.requested) { drainRetirement(a);return }
        if (!enabledFor(a)) { close("disabled"); return }
        if (activity.packageName != a.packageName || activity.taskId != a.task) return
        if (a.audioOnly) {
            InAppAudioBar.refresh()
            if (activity.javaClass.name == SERIES) {
                InAppAudioBar.clearFallback(a.engine)
                hideDisplay("series-page")
                a.presentation.requestNormal()
                // Native ownership, not elapsed time, completes reverse handoff.
                val confirmed=NativePlaybackSession.currentFor(activity)
                if(confirmed===a.engine && nativeStillOwns(a)==false) forget("series-return-confirmed")
            } else {
                if(a.returning || previous?.javaClass?.name==SERIES) {
                    if(nativeStillOwns(a)==false) { forget("return-owner-lost"); return }
                    finishReturn(a,resetDismissal=true)
                    log("返回事务已结束，官方音频所有权仍有效，允许再次小窗")
                }
                if (InAppMiniPlayer.displayEnabled && !a.dismissed) {
                    a.presentation.leaveNormal()
                    a.display = WeakReference(activity)
                    scheduleMount(a,0)
                }
            }
            return
        }
        if (activity.javaClass.name == SERIES) {
            if (a.returning) {
                // Native series startup consumes the audio/shared wrapper itself.
                hideDisplay("series-return")
                returnOwnerTimeout.cancel()
                returnOwnerTimeout.postDelayed({
                    if (active === a && a.returning) {
                        val c = contract ?: return@postDelayed
                        if (NativePlaybackSession.currentFor(activity) === a.engine) forget("returned-same-engine")
                        else if (NativePlaybackSession.currentFor(activity) != null) close("return-new-engine")
                        else forget("return-native-unconfirmed")
                    }
                },5000L)
            } else close("new-series")
            return
        }
        a.display = WeakReference(activity)
        scheduleMount(a,0)
    }

    private fun scheduleMount(a: Active, attempt: Int) {
        if(a.retirement.requested || InAppAudioBar.isFallback(a.engine))return
        val existing=a.visibleHost
        val display=a.display.get()
        // Keep the in-flight frame verification for the exact current host.
        if(existing!=null && display!=null && existing.isAttachedToWindow &&
            InAppMiniPlayer.isShowingHost(display,a.engine,existing) && NativeVideoHostBridge.bound(a.wrapper,a.engine,existing))return
        if(!a.presentation.requestMini()) return
        val ticket = a.mountEpoch.next()
        a.mountEpoch.postDelayed(ticket,{
            if (active !== a || a.retirement.requested || a.returning || a.dismissed || a.feedTakeover || !a.mountEpoch.valid(ticket) ||
                !InAppMiniPlayer.displayEnabled ||
                PlaybackCoordinator.isAppBackground()) return@postDelayed
            val c = contract ?: return@postDelayed
            val activity = a.display.get() ?: foreground.get()
            if (activity == null || !alive(activity) || activity.javaClass.name == SERIES ||
                activity.taskId != a.task || activity.packageName != a.packageName) return@postDelayed
            if(UiWorkBudget.busy()) { scheduleMount(a,attempt);return@postDelayed }
            guarded("mount") {
                if (!owns(c,a)) { forget("manager-owner-changed"); return@guarded }
                val actual = engine(c,a.wrapper)
                if (actual == null || !NativePlaybackSession.isEngine(actual) ||
                    NativeMetadataAccess.call(actual,"isReleased") == true) {
                    if (attempt < 4) scheduleMount(a,attempt+1)
                    else if (a.audioOnly) hideDisplay("no-live-engine") else close("no-live-engine")
                    return@guarded
                }
                if(PlaybackTransport.authoritative() && !VideoPresentationCoordinator.authorizeVideo(actual,true)) {
                    if(attempt<4)scheduleMount(a,attempt+1)
                    else InAppAudioBar.fallback(null,actual,"manager-session-unconfirmed")
                    return@guarded
                }
                if(!ExtraSurfaceMiniBackend.permitsHostTransfer(actual)) {
                    if(attempt<4)scheduleMount(a,attempt+1)
                    else InAppAudioBar.fallback(null,actual,"extra-output-retiring")
                    return@guarded
                }
                if(!InAppMiniPlayer.mayMount(a)) {
                    if(attempt<4)scheduleMount(a,attempt+1)
                    else InAppAudioBar.fallback(null,actual,"display-owned")
                    return@guarded
                }
                if(!reconcileHosts(c,a,a.wrapper,actual)) {
                    if(attempt<4)scheduleMount(a,attempt+1)
                    return@guarded
                }
                // Reconciliation can invalidate a ticket when the native
                // owner changed. Start a fresh attempt, not a stale transfer.
                if(!a.mountEpoch.valid(ticket)) { scheduleMount(a,attempt);return@guarded }
                a.display=WeakReference(activity)
                if (foreground.get() !== activity || !activity.hasWindowFocus()) {
                    if (attempt < 4) scheduleMount(a,attempt+1)
                    return@guarded
                }
                if(a.visibleHost!=null) {
                    // Only one module host can be live while replacing an
                    // Activity/window. Restore the old one before allocating a candidate.
                    if(!hideDisplay("replace-manager-display"))return@guarded
                    a.display=WeakReference(activity)
                    a.presentation.leaveNormal()
                    scheduleMount(a,attempt)
                    return@guarded
                }
                val hidden=a.hiddenHost ?: return@guarded
                if(a.hiddenSnapshot==null && a.visibleHost==null)
                    a.hosts.capture(a.wrapper,actual,hidden,NativeVideoHostBridge.snapshot(a.wrapper,actual,hidden))
                if (a.hiddenSnapshot == null) {
                    a.presentation.fail()
                    if(a.audioOnly)InAppAudioBar.fallback(null,actual,"manager-no-host-contract")
                    return@guarded
                }
                val snapshot=a.hiddenSnapshot ?: return@guarded
                val plan=VideoRenderController.plan(snapshot,actual,activity)
                if(plan.requiresFixed && plan.fixedSize==null) {
                    a.presentation.fail()
                    if(a.audioOnly)InAppAudioBar.fallback(null,actual,"manager-no-stable-size")
                    return@guarded
                }
                val nativeOwner=a.hosts.owner
                fun hostStillHeld(host:FrameLayout):Boolean=runCatching {
                    val currentWrapper=wrapper(c)
                    (currentWrapper!=null && !NativeHostOwnership.mayDetach(c.host,c.engine,currentWrapper,host)) ||
                        !NativeHostOwnership.mayDetach(c.host,c.engine,nativeOwner.wrapper,host)
                }.getOrDefault(true)
                fun liveDisplay()=active===a && !a.retirement.requested && a.hosts.owns(nativeOwner) &&
                    a.engine===actual && a.display.get()===activity && owns(c,a)
                val actions=InAppMiniPlayer.DisplayActions(
                    { liveDisplay() && NativePlaybackSession.playing(actual) },
                    { if(liveDisplay())togglePlayback() },
                    { if(liveDisplay())expand(activity) },
                    { if(liveDisplay())dismissDisplay() },
                    { if(liveDisplay())minimizeDisplay() })
                val mounted=InAppMiniPlayer.mountTransferred(activity,actual,a,actions,fixedSize=plan.fixedSize,
                    rollback={ host ->
                        if(!hostStillHeld(host)) {
                            a.hosts.visible?.takeIf { it.host===host }?.let(a.hosts::clearVisible)
                            true
                        } else if(!a.hosts.owns(nativeOwner) || !NativeVideoHostBridge.bound(nativeOwner.wrapper,actual,host))false
                        else runCatching {
                            fun stillOwns()=active===a && a.hosts.owns(nativeOwner) &&
                                wrapper(c)===nativeOwner.wrapper && engine(c,nativeOwner.wrapper)===actual &&
                                NativeVideoHostBridge.bound(nativeOwner.wrapper,actual,host)
                            restoreManagerHost(c,nativeOwner.wrapper,actual,host,snapshot,::stillOwns).also { restored->
                                if(restored)a.hosts.visible?.takeIf { it.host===host }?.let(a.hosts::clearVisible)
                            }
                        }.getOrDefault(false)
                    }) { host ->
                    val reservation=a.hosts.reserve(nativeOwner,host) ?: return@mountTransferred false
                    try {
                        fun current()=active===a && !a.retirement.requested && a.hosts.owns(nativeOwner) &&
                            wrapper(c)===nativeOwner.wrapper && engine(c,nativeOwner.wrapper)===actual &&
                            matchesModel(c,a,currentModel(c)) && a.mountEpoch.valid(ticket)
                        val bound=VideoRenderController.mount(a,nativeOwner.wrapper,actual,hidden,host,snapshot,plan,
                            current=::current,prepare={
                                c.withoutSurface.invoke(nativeOwner.wrapper,true)
                                current()
                            },commit={
                                c.audioMode.invoke(nativeOwner.wrapper,false)
                                current()
                            })
                        require(bound)
                        log("应用内视频宿主已绑定 page="+activity.javaClass.simpleName)
                        true
                    } catch(error:Throwable) {
                        LogUtil.error("剧集小窗原生宿主绑定失败",error)
                        false
                    } finally {
                        // A reentrant engine callback cannot erase the
                        // candidate before native binding has settled.
                        a.hosts.settle(reservation,hostStillHeld(host))
                    }
                }
                if(a.retirement.requested) { drainRetirement(a);return@guarded }
                if (!mounted) {
                    if (a.audioOnly) { a.presentation.fail(); if(hideDisplay("host-bind-failed"))InAppAudioBar.fallback(null,actual,"manager-host-bind-failed") }
                    else if (attempt < 4) scheduleMount(a,attempt+1) else close("host-bind-failed")
                } else {
                    val expected=actual
                    val targetHost=a.visibleHost
                    VideoRenderController.mountedMini(a.presentation,nativeOwner.wrapper,expected,targetHost,"manager-mini",plan,snapshot,
                        { active===a && a.hosts.owns(nativeOwner) && a.engine===expected && a.display.get()===activity &&
                            a.mountEpoch.valid(ticket) && a.visibleHost===targetHost && !a.returning }) {
                        a.presentation.fail()
                        if(hideDisplay("surface-unavailable"))InAppAudioBar.fallback(null,expected,"manager-surface-unavailable")
                    }

                }
            }
        },maxOf(if (attempt == 0) 120L else 250L * attempt,UiWorkBudget.delay()))
    }

    fun onDestroyed(activity: Activity) {
        if (foreground.get() === activity) foreground.clear()
        val a = active ?: return
        if (a.display.get() === activity) {
            hideDisplay("display-destroyed")
            if(active===a && a.display.get()===activity)a.display.clear()
        }
    }

    fun onConfirmedEngine(engine: Any, action: String) {
        if (!onMain()) return
        val a = active ?: return
        val c = contract ?: return
        if(a.retirement.requested) { drainRetirement(a);return }
        guarded("engine-event") {
            val current = engine(c,wrapper(c))
            if (action == "play" && current !== a.engine && !owns(c,a) && engine === a.engine) {
                forget("official-manager-returned-engine")
            } else if (action == "play" && current === engine && owns(c,a)) {
                if(!reconcileHosts(c,a,a.wrapper,engine))return@guarded
                if (a.audioOnly) {
                    if (InAppMiniPlayer.displayEnabled && !a.dismissed && !a.returning &&
                        foreground.get()?.javaClass?.name != SERIES) scheduleMount(a,0)
                } else if (!a.returning) scheduleMount(a,0)
                else forget("native-return-confirmed")
            } else if (action == "play" && !a.advancing && engine !== a.engine && current !== engine) {
                if (a.returning) {
                    if (owns(c,a)) close("return-new-player") else forget("return-owner-changed")
                } else close("another-video-playing")
            } else if (action.startsWith("release") && engine === a.engine && !a.advancing && !a.returning) {
                main.post {
                    if (active === a && !a.advancing && !a.returning &&
                        runCatching { engine(c,wrapper(c)) === engine }.getOrDefault(false) &&
                        NativeMetadataAccess.call(engine,"isReleased") == true) forget("engine-released")
                }
            }
        }
    }
    fun playing(): Boolean = active?.let { NativePlaybackSession.playing(it.engine) } == true
    fun togglePlayback() {
        val a = active ?: return
        val c = contract ?: return
        if(a.retirement.requested)return
        guarded("toggle") {
            if (!owns(c,a)) { forget("toggle-owner-changed"); return@guarded }
            PlaybackTransport.toggle(a.engine,PlaybackTransport.Reason.MINI)
        }
    }
    fun expand(activity: Activity) {
        val a = active ?: return
        val c = contract ?: return
        if (a.retirement.requested || a.returning || !alive(activity) || activity.taskId != a.task) return
        guarded("return") {
            if (!owns(c,a)) { forget("return-owner-changed"); return@guarded }
            val model = currentModel(c)
            val vid = id(c.vid,model) ?: return@guarded
            val sid = seriesId(c,model) ?: return@guarded
            if (!matchesModel(c,a,model)) return@guarded
            // The official notification continuation route uses these two IDs.
            // Let the native series startup handle the audio-manager reverse handoff.
            val intent = Intent(activity,a.seriesClass)
                .setAction("com.dragon.read.action.series.notification.continue.play")
                .putExtra("material_id",vid).putExtra("short_series_id",sid)
                .putExtra("is_from_outside_push",1)
                .putExtra(SHARE,true).putExtra(AUDIO,true)
            beginReturn(a)
            InAppAudioBar.hideWindow()
            if (!hideDisplay("return-to-series")) { finishReturn(a,failed=true); return@guarded }
            try {
                activity.startActivity(intent)
                log("请求原生剧集继续播放入口")
            } catch (e: Throwable) {
                finishReturn(a)
                a.display=WeakReference(activity)
                scheduleMount(a,0)
                throw e
            }
            returnTimeout.postDelayed({
                if (active === a && a.returning) {
                    val front = foreground.get()
                    if(nativeStillOwns(a)==false) {
                        forget("return-owner-lost")
                    } else if(front?.javaClass?.name!=SERIES) {
                        finishReturn(a)
                        a.display=WeakReference(front)
                        scheduleMount(a,0)
                    } else {
                        // Keep actual native ownership but finish the display
                        // transaction. Normal series must never be overlaid.
                        finishReturn(a)
                        log("返回全集显示事务结束，原生管理器仍持有会话")
                    }
                }
            },3500L)
        }
    }
    private fun forget(reason: String) {
        val a=active ?: return
        requestRetirement(a,reason,false)
    }
    private fun requestRetirement(a:Active,reason:String,release:Boolean) {
        if(active!==a)return
        a.retirement.request(reason,release)
        cancelLeaseTasks()
        a.mountEpoch.invalidate()
        drainRetirement(a)
    }
    /** Never discard bookkeeping or remove a module host until its native
     * ownership has settled. A close can release only its exact live model. */
    private fun drainRetirement(a:Active) {
        if(active!==a || !a.retirement.begin())return
        try {
            val c=contract
            if(!a.hosts.mountPending()) {
                if(c!=null && a.retirement.wantsRelease && !a.retirement.releaseAttempted) {
                    guarded("retire-release") {
                        if(owns(c,a) && matchesModel(c,a,currentModel(c)) && engine(c,a.wrapper)===a.engine &&
                            a.retirement.claimRelease()) {
                            c.release.invoke(c.manager)
                            LogUtil.incr("seriesMiniNativeRelease")
                        }
                    }
                }
                if(a.hosts.visible==null || hideDisplay("retire-manager")) {
                    if(active!==a)return
                    active=null
                    InAppMiniPlayer.unmountTransferred(null,a)
                    InAppAudioBar.refresh()
                    log("会话结束 reason="+a.retirement.reason)
                    return
                }
            }
            if(a.retirement.reserveRetry())main.postDelayed({
                a.retirement.consumeRetry()
                if(active===a)drainRetirement(a)
            },250L)
            FeatureTrace.route("series-mini-host-ownership",FeatureTrace.Stage.BLOCKED,"retirement awaiting native host release")
        } finally { a.retirement.end() }
    }
    fun close(reason: String) {
        val a=active ?: return
        if (!onMain()) {
            main.post { if(active===a)requestRetirement(a,reason,true) }
            return
        }
        requestRetirement(a,reason,true)
    }
}
