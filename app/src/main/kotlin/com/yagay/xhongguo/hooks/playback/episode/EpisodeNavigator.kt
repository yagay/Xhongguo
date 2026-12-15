package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/**
 * An independent, fail-closed native episode navigator.
 *
 * Do not seek, call TTVideoEngine.play, recreate Activities, synthesize
 * gestures, or replace the current playback engine.  Select a page only
 * through the real inner video list's ViewPager / RecyclerView, after its
 * selected position and adapter count match the native episode data list.
 * The existing VideoShop / TTVideoEngine observers confirm actual playback.
 */
internal object EpisodeNavigator {
    data class Controls(val previous: Boolean = false, val next: Boolean = false)

    private const val SERIES_ACTIVITY =
        "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    private const val TIMEOUT_MS = 8000L
    private val main = Handler(Looper.getMainLooper())

    private data class Target(
        val activity: Activity,
        val model: FullSeriesMediaInfo.NavigationCandidate,
        val view: Any,
        val type: String
    )
    private data class Pending(
        val activity: WeakReference<Activity>,
        val destination: EpisodeNavigationTransaction.Destination,
        val started: Long,
        val direction: Int,
        val sourceEngine:WeakReference<Any>,
        val sourceEngineId:String?,
        val sourceGeneration:Long,
        val sourceBusinessId:String,
        var sawNativeStart: Boolean = false,
        var observedEngine: WeakReference<Any> = WeakReference(null),
        var observedGeneration:Long=-1L,
        var observedVideoId:String?=null,
        val progress:EpisodeNavigationTransaction.Progress=EpisodeNavigationTransaction.Progress()
    )
    private val transactions=EpisodeNavigationTransaction<Pending>(EpisodeNavigationTransaction.sharedGate)
    private val pending get()=transactions.current()
    private var lastUnsupportedAt = 0L
    private var lastCapabilityDiagnosticAt = 0L
    private var lastCapabilityReason = ""
    private var lastViewDiagnosticAt = 0L

    private fun reportCapability(
        reason: String, activity: Activity?, engine: Any?,
        model: FullSeriesMediaInfo.NavigationCandidate? = null
    ) {
        val now = SystemClock.uptimeMillis()
        if (reason == lastCapabilityReason &&
            now - lastCapabilityDiagnosticAt in 0L..12000L) return
        lastCapabilityDiagnosticAt = now
        lastCapabilityReason = reason
        LogUtil.info("系统媒体切集: EpisodeNavigator v4 导航能力" +
            " reason=$reason" +
            " page=" + (activity?.javaClass?.simpleName ?: "none") +
            " engine=" + (engine != null) +
            " model=" + (model != null) +
            " index=" + (model?.currentIndex ?: -1) +
            " listCount=" + (model?.listCount ?: -1) +
            " prev=" + (model?.previousVideoId != null) +
            " next=" + (model?.nextVideoId != null))
        LogUtil.incr("systemMediaEpisodeCapabilityChecked")
    }

    private fun call(obj: Any?, methodName: String, vararg params: Any): Any? {
        if (obj == null) return null
        return try {
            val method = ClassMemberIndex.publicMethods(obj.javaClass).firstOrNull { method ->
                method.name == methodName && method.parameterCount == params.size &&
                    method.parameterTypes.indices.all { i ->
                        val type = method.parameterTypes[i]
                        val value = params[i]
                        if (type.isPrimitive) {
                            (type == Integer.TYPE && value is Int) ||
                            (type == java.lang.Boolean.TYPE && value is Boolean)
                        } else type.isInstance(value)
                    }
            } ?: return null
            method.invoke(obj, *params)
        } catch (_: Throwable) { null }
    }

    private fun extendsClass(obj: Any, target: String): Boolean {
        var type: Class<*>? = obj.javaClass
        while (type != null) {
            if (type.name == target) return true
            type = type.superclass
        }
        return false
    }

    private fun matchesPager(view: View, index: Int, count: Int): Boolean {
        val adapter = call(view, "getAdapter") ?: return false
        val adapterCount = (call(adapter, "getItemCount") as? Number)?.toInt()
            ?: (call(adapter, "getCount") as? Number)?.toInt()
        if (adapterCount != count) return false
        return (call(view, "getCurrentItem") as? Number)?.toInt() == index
    }

    private fun matchesRecycler(view: View, index: Int, count: Int): Boolean {
        val adapter = call(view, "getAdapter") ?: return false
        if ((call(adapter, "getItemCount") as? Number)?.toInt() != count)
            return false
        val manager = call(view, "getLayoutManager") ?: return false
        // A horizontally scrolling episode selector must never be mistaken
        // for the vertically scrolling video page.
        if ((call(manager, "getOrientation") as? Number)?.toInt() != 1)
            return false
        val selected = (call(manager, "findFirstCompletelyVisibleItemPosition")
            as? Number)?.toInt()
            ?: (call(manager, "findFirstVisibleItemPosition")
                as? Number)?.toInt()
        if (selected != index) return false
        return view.height >= 300 && view.width >= 200
    }

    private fun locate(activity: Activity, model: FullSeriesMediaInfo.NavigationCandidate): Target? {
        model.pager?.let { return Target(activity,model,it,"pager") }
        val fragmentView = call(model.fragment, "getView") as? View
            ?: return null
        val candidates = ArrayList<Target>()
        var pagerSeen = 0
        var recyclerSeen = 0
        var pagerSameCount = 0
        var recyclerSameCount = 0
        val queue = java.util.ArrayDeque<View>()
        queue.addLast(fragmentView)
        var scanned = 0
        while (queue.isNotEmpty() && scanned++ < 300) {
            val view = queue.removeFirst()
            if (extendsClass(view, "androidx.viewpager2.widget.ViewPager2") ||
                extendsClass(view, "androidx.viewpager.widget.ViewPager")) {
                pagerSeen++
                val adapter = call(view, "getAdapter")
                val count = (call(adapter, "getItemCount") as? Number)?.toInt()
                    ?: (call(adapter, "getCount") as? Number)?.toInt()
                if (count == model.listCount) pagerSameCount++
                if (matchesPager(view, model.currentIndex, model.listCount)) {
                    candidates.add(Target(activity, model, view, "pager"))
                }
            } else if (extendsClass(view, "androidx.recyclerview.widget.RecyclerView")) {
                recyclerSeen++
                val adapter = call(view, "getAdapter")
                if ((call(adapter, "getItemCount") as? Number)?.toInt() ==
                    model.listCount) recyclerSameCount++
                if (matchesRecycler(view, model.currentIndex, model.listCount))
                    candidates.add(Target(activity, model, view, "recycler"))
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) queue.addLast(view.getChildAt(i))
            }
        }
        // A matching ViewPager is authoritative; its internal RecyclerView
        // may also match. For an ambiguous set of independent page controls,
        // refuse to navigate rather than driving the wrong list.
        val now = SystemClock.uptimeMillis()
        if (now - lastViewDiagnosticAt > 12000L) {
            lastViewDiagnosticAt = now
            LogUtil.info("系统媒体切集: 原生导航视图检测" +
                " viewsScanned=" + scanned + " pagerSeen=" + pagerSeen +
                " pagerSameCount=" + pagerSameCount +
                " recyclerSeen=" + recyclerSeen +
                " recyclerSameCount=" + recyclerSameCount +
                " matched=" + candidates.size + " evidence=" + model.evidence)
        }
        val pagers = candidates.filter { it.type == "pager" }
        return when {
            pagers.size == 1 -> pagers[0]
            pagers.size > 1 -> null
            candidates.size == 1 -> candidates[0]
            else -> null
        }
    }

    private fun resolve(activity: Activity?, engine: Any?): Target? {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            reportCapability("not-main-thread", activity, engine)
            return null
        }
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            reportCapability("not-active-series-activity", activity, engine)
            return null
        }
        if (engine == null) {
            reportCapability("no-active-video-engine", activity, null)
            return null
        }
        val model = FullSeriesMediaInfo.navigationCandidate(activity, engine)
        if (model == null) {
            reportCapability("no-matching-native-episode-model", activity, engine)
            return null
        }
        val target = locate(activity, model)
        reportCapability(
            if (target == null) "no-matching-native-pager"
            else "ready-" + target.type,
            activity, engine, model)
        return target
    }

    private data class ControlSample(val engine:WeakReference<Any>,val owner:WeakReference<Activity>,
        val generation:Long,val vid:String,val revision:Long,val at:Long,val value:Controls)
    private var controlSample:ControlSample?=null
    fun invalidateControls() { controlSample=null }
    fun controls(activity:Activity?,engine:Any?):Controls {
        if(EpisodeNavigationTransaction.busy() || !PlaybackTransport.episodeAllowed(true))return Controls()
        if(engine==null || PlaybackTransport.current()!==engine)return Controls()
        val identity=NativePlaybackSession.identity(engine)
        if(identity==null)return Controls()
        fun stillCurrent()=PlaybackTransport.current()===engine && pending==null &&
            PlaybackTransport.episodeAllowed(true) &&
            (identity==null || PlaybackDisplaySnapshot.valid(identity))
        if(NativeSeriesMiniBridge.audioOwned(engine)) {
            val result=NativeSeriesMiniBridge.audioEpisodeControls(engine)
            return if(stillCurrent())result else Controls()
        }
        val owner=NativePlaybackSession.owner()?.takeIf { NativePlaybackSession.currentFor(it)===engine } ?: activity
        val generation=NativePlaybackSession.generation()
        val vid=NativePlaybackSession.videoId(engine)
        val revision=MediaMetadataRepository.revision()
        val now=SystemClock.uptimeMillis()
        val cacheable=android.os.Looper.myLooper()==android.os.Looper.getMainLooper() &&
            owner!=null && !owner.isDestroyed && !owner.isFinishing && vid!=null &&
            NativePlaybackSession.engine()===engine && !PlaybackTransport.inProgress()
        if(cacheable)controlSample?.takeIf { it.engine.get()===engine && it.owner.get()===owner &&
            it.generation==generation && it.vid==vid && it.revision==revision && now-it.at in 0L..5000L }?.let { return it.value }
        val target=resolve(owner,engine) ?: return Controls()
        if(identity.videoId==null &&
            MediaMetadataRepository.businessIdentity(engine)!=target.model.currentVideoId)return Controls()
        val result=Controls(previous=target.model.previousVideoId!=null,next=target.model.nextVideoId!=null)
        if(!stillCurrent())return Controls()
        if(cacheable && vid!=null)controlSample=ControlSample(WeakReference(engine),WeakReference(owner),generation,vid,revision,now,result)
        return result
    }

    fun navigate(direction:Int,activity:Activity?,engine:Any?):Boolean =
        PlaybackTransport.navigate(engine,activity,direction)

    /** Only the command gateway dispatches an episode transaction. */
    internal fun dispatch(direction: Int, activity: Activity?, engine: Any?, userInitiated:Boolean=true): Boolean {
        if(Looper.myLooper()!=Looper.getMainLooper())return PlaybackTransport.episodeRejected("not-main-thread")
        invalidateControls()
        if (AudioFocusCoordinator.blocksEpisodeNavigation()) {
            LogUtil.info("系统媒体切集: 音频中断期间禁止切集")
            return false
        }
        if (direction != 1 && direction != -1) return false
        if (EpisodeNavigationTransaction.busy()) {
            LogUtil.info("系统媒体切集: 已有待确认指令，忽略重复按钮")
            return false
        }
        if(engine==null || PlaybackTransport.current()!==engine || !PlaybackTransport.episodeAllowed(userInitiated))
            return PlaybackTransport.episodeRejected("dispatch-authorization")
        val source=NativePlaybackSession.identity(engine) ?: return PlaybackTransport.episodeRejected("dispatch-identity")
        if(NativeSeriesMiniBridge.audioOwned(engine)) {
            val controls=NativeSeriesMiniBridge.audioEpisodeControls(engine)
            if(!(if(direction>0)controls.next else controls.previous))
                return PlaybackTransport.episodeRejected("audio-target-unavailable")
            if(!PlaybackTransport.authorizeEpisode(source,userInitiated))return false
            return NativeSeriesMiniBridge.navigateAudioEpisode(direction,engine)
        }
        val owner=NativePlaybackSession.owner()?.takeIf { NativePlaybackSession.currentFor(it)===engine } ?: activity
        val target = resolve(owner, engine)
        if (target == null) {
            val now = SystemClock.uptimeMillis()
            if (now - lastUnsupportedAt > 1500L) {
                lastUnsupportedAt = now
                LogUtil.warn("系统媒体切集: 未找到匹配当前原生剧集列表的导航组件")
                LogUtil.incr("systemMediaEpisodeNavigatorUnavailable")
            }
            return false
        }
        val businessId=MediaMetadataRepository.businessIdentity(engine)
        if(source.videoId==null && businessId!=target.model.currentVideoId)
            return PlaybackTransport.episodeRejected("missing-verified-source-video")
        val destination = (if(direction>0)target.model.nextIndex else target.model.previousIndex)
            ?: return PlaybackTransport.episodeRejected("no-adjacent-episode")
        val destinationId = if (direction > 0) target.model.nextVideoId
            else target.model.previousVideoId
        if (destination !in 0 until target.model.listCount || destinationId == null) {
            LogUtil.info("系统媒体切集: 已到当前全集边界或目标视频未确认")
            return false
        }
        val epoch=PlaybackCoordinator.gate.epoch()
        if(!PlaybackDisplaySnapshot.valid(source) || target.activity.isFinishing || target.activity.isDestroyed)
            return PlaybackTransport.episodeRejected("source-changed")
        if(!PlaybackTransport.authorizeEpisode(source,userInitiated))return false
        val authorizedEpoch=PlaybackCoordinator.gate.epoch()
        // Authorization may synchronously invoke native focus callbacks. Resolve again
        // before moving the pager; a reused decoder must still own the same episode.
        val live=resolve(owner,engine) ?: return PlaybackTransport.episodeRejected("target-lost-after-authorization")
        if(!PlaybackDisplaySnapshot.valid(source) || live.view!==target.view ||
            live.model.currentVideoId!=target.model.currentVideoId ||
            live.model.currentIndex!=target.model.currentIndex ||
            live.model.seriesId!=target.model.seriesId ||
            (if(direction>0)live.model.nextVideoId else live.model.previousVideoId)!=destinationId ||
            (if(direction>0)live.model.nextIndex else live.model.previousIndex)!=destination ||
            MediaMetadataRepository.businessIdentity(engine)!=businessId ||
            PlaybackCoordinator.gate.epoch()!=authorizedEpoch ||
            !PlaybackCoordinator.permitsAutomaticPlayback())
            return PlaybackTransport.episodeRejected("target-changed-after-authorization")
        LogUtil.info("系统媒体切集: authorized sdkVid="+(source.videoId!=null)+
            " businessVid="+(businessId!=null)+" user="+userInitiated+" epochChanged="+(epoch!=authorizedEpoch))
        val p = Pending(WeakReference(target.activity),
            EpisodeNavigationTransaction.Destination(target.model.seriesId,destination,destinationId),
            SystemClock.uptimeMillis(),direction,WeakReference(engine),source.videoId,source.generation,target.model.currentVideoId)
        if(!transactions.begin(p))return PlaybackTransport.episodeRejected("transaction-busy")
        val dispatched = try {
            when (target.type) {
                "pager" -> {
                    // Use the actual AndroidX pager's page-selected callback,
                    // not a synthetic touch event or direct engine call.
                    val method = ClassMemberIndex.publicMethods(target.view.javaClass).firstOrNull {
                        it.name == "setCurrentItem" && it.parameterCount == 2 &&
                            it.parameterTypes[0] == Integer.TYPE &&
                            it.parameterTypes[1] == java.lang.Boolean.TYPE
                    }
                    if (method == null) false else {
                        method.invoke(target.view, destination, true)
                        true
                    }
                }
                "recycler" -> {
                    // This is only an exact, vertical, visible-position match
                    // against the SAME native episode list.
                    val method = ClassMemberIndex.publicMethods(target.view.javaClass).firstOrNull {
                        it.name == "smoothScrollToPosition" && it.parameterCount == 1 &&
                            it.parameterTypes[0] == Integer.TYPE
                    }
                    if (method == null) false else {
                        method.invoke(target.view, destination)
                        true
                    }
                }
                else -> false
            }
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体切集: 原生导航抛出异常 " +
                e.javaClass.simpleName + ": " + e.message)
            false
        }
        if (!dispatched) {
            transactions.finish(p)
            LogUtil.incr("systemMediaEpisodeDispatchFailed")
            return PlaybackTransport.episodeRejected("native-pager-dispatch-failed")
        }
        LogUtil.info("系统媒体切集: 已交给原生列表 " +
            "type=${target.type} direction=${if (direction > 0) "next" else "previous"}" +
            " sourceIndex=${target.model.currentIndex} targetIndex=$destination" +
            " seriesVerified=${target.model.seriesId != null}")
        LogUtil.incr("systemMediaEpisodeDispatched")
        // No auto-retry. Verify the target video is really playing before
        // announcing success or modifying the media card's episode metadata.
        transactions.verify(verification,p) { checkPending(p) }
        return true
    }

    private val verification=EpochTaskGroup(main)
    private fun settle(task:Pending):Boolean {
        if(!transactions.finish(task))return false
        verification.cancel()
        invalidateControls()
        InAppAudioBar.refresh()
        SystemMediaBridge.onEpisodeNavigationSettled()
        return true
    }
    private fun checkPending(task: Pending) {
        if (pending !== task) return
        if (task.sawNativeStart && finishIfPlayingTarget(task)) return
        if (SystemClock.uptimeMillis() - task.started >= TIMEOUT_MS) {
            if(!settle(task))return
            LogUtil.warn("系统媒体切集: 超时，未确认目标视频开始播放" +
                " targetIndex=${task.destination.index} nativeStart=${task.sawNativeStart}")
            LogUtil.incr("systemMediaEpisodeUnconfirmed")
            return
        }
        // Waiting for the real video. Do not inject another play request.
    }

    private fun finishIfPlayingTarget(task: Pending): Boolean {
        if (pending !== task || !task.sawNativeStart) return false
        val activity = task.activity.get() ?: return false
        val engine = task.observedEngine.get() ?: return false
        val confirmed=NativePlaybackSession.engine()
        if(confirmed!=null && confirmed!==engine)return false
        if(!NativePlaybackSession.matches(engine,engine,task.observedVideoId,task.observedGeneration))return false
        if (!NativePlaybackSession.playing(engine)) return false
        val candidate = FullSeriesMediaInfo.navigationCandidate(activity, engine) ?: return false
        if(!task.destination.matches(candidate.seriesId,candidate.currentIndex,candidate.currentVideoId))return false
        val progress = PlaybackSdkContract.freshNavigationPosition(engine) ?: return false
        if(!task.progress.observed(activity,engine,task.observedVideoId,task.observedGeneration,progress))return false
        if(!settle(task))return false
        LogUtil.info("系统媒体切集: 目标集播放进度确认 " +
            "direction=" + (if (task.direction > 0) "next" else "previous") +
            " targetIndex=" + task.destination.index +
            " progressDeltaMs=" + task.progress.delta)
        LogUtil.incr("systemMediaEpisodeConfirmed")
        return true
    }

    /** Retire the page request on a confirmed manager handoff, not on source
     * decoder release (a normal episode switch can release its source). */
    fun onPlaybackEvent(event:PlaybackEvent) {
        val task=pending ?: return
        fun deliver() {
            if(pending!==task || !event.current())return
            if(event.identity?.ownership==NativePlaybackSession.Ownership.AUDIO_MANAGER)settle(task)
            else onNativePlayback(event.owner,event.engine,true)
        }
        if(Looper.myLooper()==Looper.getMainLooper())deliver() else main.post { deliver() }
    }
    /** Called by the existing native playback observer, not a new global Hook. */
    fun onNativePlayback(activity: Activity?, engine: Any?, playing: Boolean): Boolean {
        val task=pending ?: return false
        if(!playing || activity!==task.activity.get() || engine==null)return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val reference=WeakReference(engine)
            val nativeId=NativePlaybackSession.videoId(engine)
            val generation=NativePlaybackSession.identity(engine)?.generation
            main.post {
                val observed=reference.get() ?: return@post
                if(pending===task && NativePlaybackSession.videoId(observed)==nativeId &&
                    NativePlaybackSession.identity(observed)?.generation==generation)
                    observeNativePlayback(task,observed)
            }
            return false
        }
        return observeNativePlayback(task,engine)
    }

    private fun observeNativePlayback(task:Pending,engine:Any):Boolean {
        if(pending!==task || task.activity.get()==null)return false
        val identity=NativePlaybackSession.identity(engine)
        if(identity==null)return false
        val engineId=identity.videoId
        val generation=identity.generation
        val newEngine = engine !== task.sourceEngine.get()
        val changedNativeId = engineId != null && task.sourceEngineId != null &&
            engineId != task.sourceEngineId
        // These IDs need not equal SaasVideoData.vid. Require a *new*
        // native play event and independently validate current list/index.
        val changedBusinessId = generation!=task.sourceGeneration &&
            MediaMetadataRepository.businessIdentity(engine)?.let {
                it!=task.sourceBusinessId && it==task.destination.videoId
            }==true
        if (!newEngine && !changedNativeId && !changedBusinessId) return false
        // Repeated native callbacks from one target must not keep resetting
        // the baseline; verify an actual progress delta over time.
        if(task.sawNativeStart && task.observedEngine.get()===engine &&
            task.observedGeneration==generation && task.observedVideoId==engineId)
            return finishIfPlayingTarget(task)
        task.sawNativeStart = true
        task.observedEngine = WeakReference(engine)
        task.observedGeneration=generation
        task.observedVideoId=engineId
        task.progress.reset()
        val owner=task.activity.get() ?: return false
        PlaybackSdkContract.freshNavigationPosition(engine)?.let {
            task.progress.observed(owner,engine,engineId,generation,it)
        }
        LogUtil.info("系统媒体切集: 已捕获新原生播放" +
            " newEngine=" + newEngine +
            " changedNativeId=" + changedNativeId + " changedBusinessId="+changedBusinessId +
            " targetIndex=" + task.destination.index)
        return finishIfPlayingTarget(task)
    }

    fun onActivityDestroyed(activity:Activity) {
        val task=pending ?: return
        if(task.activity.get()===activity && transactions.finish(task)) {
            verification.cancel()
            invalidateControls()
        }
    }
    fun reset() {
        verification.cancel()
        invalidateControls()
        transactions.reset()
        lastCapabilityReason = ""
        lastCapabilityDiagnosticAt = 0L
    }
}
