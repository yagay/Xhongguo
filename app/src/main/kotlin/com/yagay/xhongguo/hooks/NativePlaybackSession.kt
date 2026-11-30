package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/**
 * Read-only authority for the current confirmed TTVideoEngine. A play call
 * is a request, not a playing event. All commits and callbacks run on main.
 * No play, pause, Surface, release or Activity calls originate here.
 */
internal object NativePlaybackSession {
    private const val ENGINE = "com.ss.ttvideoengine.TTVideoEngine"
    private const val MAIN = "com.dragon.read.pages.main.MainFragmentActivity"
    private const val SERIES = "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    private val main = Handler(Looper.getMainLooper())
    private data class Snapshot(val engine: WeakReference<Any>,
        val owner: WeakReference<Activity>, val videoId: String?, val playing: Boolean,
        val generation: Long, val ownership: Ownership = Ownership.PAGE)
    enum class Ownership { PAGE, SHARED_ADAPTER, AUDIO_MANAGER }
    fun ownership(): Ownership? = current?.ownership
    /** UI readers use the already committed event, not independent SDK polling.
     * This deliberately does not authorize native transport. */
    fun pausedFor(activity:Activity?):Boolean? {
        val snapshot=current ?: return null
        if(activity==null || snapshot.owner.get()!==activity ||
            snapshot.engine.get()==null || activity.isDestroyed || activity.isFinishing)return null
        return !snapshot.playing
    }
    fun confirmedPlaying(candidate: Any?): Boolean {
        val snapshot=current ?: return false
        return candidate!=null && snapshot.engine.get()===candidate && snapshot.playing &&
            playing(candidate) && ConfirmedVideoIdentity.matches(snapshot.videoId,videoId(candidate)) && current===snapshot
    }

    /** Native Y4 already transferred ownership. Do not adopt preloads. */
    fun confirmSharedOwner(candidate: Any, activity: Activity,
                           emit: (Any,String,Activity?) -> Unit): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || activity.isDestroyed || activity.isFinishing ||
            NativeBusinessResolver.knownPage(activity.javaClass) == NativeBusinessResolver.Page.UNKNOWN) return false
        val before = current ?: return false
        if (before.engine.get() !== candidate || !isEngine(candidate) ||
            NativeMetadataAccess.call(candidate,"isReleased") == true) return false
        if (before.owner.get() === activity && before.ownership != Ownership.AUDIO_MANAGER) return true
        if (!NativeSeriesMiniBridge.onSharedAdapterReturn(candidate)) return false
        advanceSerial()
        clearPending()
        val actual = playing(candidate)
        current = before.copy(owner=WeakReference(activity), playing=actual,
            ownership=Ownership.SHARED_ADAPTER)
        LogUtil.incr("nativeSharedSessionOwnerChanged")
        LogUtil.info("播放会话: 官方共享所有权转移 generation=" + before.generation +
            " page=" + activity.javaClass.simpleName + " engine=" + System.identityHashCode(candidate) +
            " playing=$actual")
        if (actual) emit(candidate,"play",activity)
        else if (before.playing) emit(candidate,"pause",activity)
        return true
    }
    @Volatile private var current: Snapshot? = null
    private var serial = 0L
    private data class Pending(val engine:WeakReference<Any>,val owner:WeakReference<Activity>,val videoId:String?,
        var confirmation:Runnable?=null)
    private var pending:Pending?=null
    private fun cancelConfirmation() {
        pending?.confirmation?.let { main.removeCallbacks(it) }
        pending?.confirmation=null
    }
    private fun advanceSerial():Long { cancelConfirmation();return ++serial }
    private fun clearPending() { cancelConfirmation();pending=null }

    fun isEngine(candidate: Any?): Boolean = candidate != null &&
        NativeMetadataAccess.extendsType(candidate.javaClass, ENGINE)
    fun state(candidate: Any?): Int? {
        if (!isEngine(candidate) || NativeMetadataAccess.call(candidate, "isReleased") == true) return null
        return PlaybackSdkContract.state(candidate)
    }
    fun playing(candidate: Any?) = state(candidate) == 1
    fun engine(): Any? = current?.engine?.get()?.takeIf {
        NativeMetadataAccess.call(it, "isReleased") != true
    }
    fun owner(): Activity? = current?.owner?.get()?.takeIf { !it.isDestroyed && !it.isFinishing }
    fun currentFor(activity:Activity?):Any? {
        val s=current ?: return null
        if(activity==null || s.owner.get()!==activity || activity.isDestroyed || activity.isFinishing)return null
        return s.engine.get()?.takeIf { NativeMetadataAccess.call(it,"isReleased")!=true && current===s }
    }
    /** Immutable identity read for display data. Still validate live SDK
     * state/VID before accepting a timeline sample. */
    data class Identity(val engine:Any,val generation:Long,val videoId:String?,val ownership:Ownership,
                        val owner:Activity?=null)
    fun identity(candidate:Any):Identity? {
        val s=current ?: return null
        if(s.engine.get()!==candidate || NativeMetadataAccess.call(candidate,"isReleased")==true)return null
        val vid=videoId(candidate)
        // A reused decoder may already expose the next VID before its play
        // callback commits a new generation. Never authorize a ticket or a
        // display sample using that unconfirmed video and the old generation.
        return if(current===s && ConfirmedVideoIdentity.matches(s.videoId,vid))
            Identity(candidate,s.generation,s.videoId,s.ownership,s.owner.get()) else null
    }
    /** Exact confirmed decoder/VID/generation match; no fallback engine
     * may authorize a deferred presentation or automatic transport. */
    fun matches(candidate:Any?,expected:Any?,vid:String?,generation:Long):Boolean {
        if(candidate==null || candidate!==expected || generation<0)return false
        val current=identity(candidate) ?: return false
        return current.generation==generation && current.videoId==vid
    }
    fun generation(): Long = current?.generation ?: -1L
    fun videoId(engine: Any?): String? = PlaybackSdkContract.videoId(engine)

    fun boundEngine(candidate: Any?): Any? {
        return NativeBusinessResolver.boundEngine(candidate)
    }
    fun matches(candidate: Any?, engine: Any): Boolean = boundEngine(candidate) === engine

    /** The official continuous-audio manager owns the engine after series exit.
     * No Activity ownership is invented; validate manager identity and actual state. */
    fun confirmTransferred(candidate: Any, emit: (Any,String,Activity?) -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper() || !NativeSeriesMiniBridge.audioOwned(candidate) ||
            !playing(candidate)) return
        val before = current
        val vid = videoId(candidate)
        if (before?.engine?.get() === candidate && before.ownership == Ownership.AUDIO_MANAGER &&
            before.playing && before.videoId == vid) return
        advanceSerial()
        clearPending()
        val epoch = ConfirmedVideoIdentity.generation(before?.engine?.get(),before?.videoId,before?.generation,
            candidate,vid,serial)
        current = Snapshot(WeakReference(candidate),WeakReference<Activity>(null),vid,true,epoch,Ownership.AUDIO_MANAGER)
        FeatureFaultGuard.run("continuity-handoff") {
            PlaybackCoordinator.onConfirmedReplacement(before?.engine?.get(),before?.owner?.get(),
                candidate,null,before?.videoId)
        }
        LogUtil.info("播放会话: 官方音频管理器确认 generation=$epoch")
        emit(candidate,"play",null)
    }

    private fun player(a: Activity?, engine: Any? = null) =
        NativeBusinessResolver.page(a, engine) != NativeBusinessResolver.Page.UNKNOWN

    fun observe(candidate: Any?, action: String, activity: Activity?,
                foreground: () -> Activity?,
                emit: (Any, String, Activity?) -> Unit) {
        if (!isEngine(candidate) || candidate == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val ref = WeakReference(candidate)
            val page = WeakReference(activity)
            main.post { ref.get()?.let { observe(it, action, page.get(), foreground, emit) } }
            return
        }
        if (action == "play" || action == "start") {
            if (NativeSeriesMiniBridge.audioOwned(candidate)) {
                confirmTransferred(candidate,emit)
                return
            }
            val page = activity?.takeIf { player(it, candidate) }
                ?: owner()?.takeIf { engine() === candidate } ?: return
            val previous = current
            val id = videoId(candidate)
            if (previous?.engine?.get() === candidate && previous.owner.get() === page &&
                previous.playing && previous.videoId == id && playing(candidate)) return
            // Repeated start callbacks for the exact pending decoder must
            // not continually reset its bounded verification deadline.
            if(pending?.engine?.get()===candidate && pending?.owner?.get()===page && pending?.videoId==id &&
                pending?.confirmation!=null && !playing(candidate))return
            UiWorkBudget.episodeRequested(candidate,id,previous?.engine?.get(),previous?.videoId)
            val ticket = advanceSerial()
            val request=Pending(WeakReference(candidate),WeakReference(page),id)
            pending=request
            val weak=request.engine
            val weakPage=request.owner
            fun check() {
                if (ticket != serial) return
                val actual = weak.get() ?: return
                val a = weakPage.get() ?: return
                if (!player(a, actual)) return
                val front = foreground()
                if (front !== a && (engine() !== actual || player(front, actual))) return
                if (!playing(actual)) return
                val before = current
                val vid = videoId(actual)
                val same = before?.engine?.get() === actual &&
                    before.owner.get() === a && before.videoId == vid && before.playing
                clearPending()
                advanceSerial()
                if (same) return
                // A pause/resume of the same native video is not a new
                // identity. Outstanding recovery checks survive only that case.
                val epoch = ConfirmedVideoIdentity.generation(before?.engine?.get(),before?.videoId,before?.generation,
                    actual,vid,serial)
                val kind = if (before?.engine?.get() === actual && before.owner.get() === a)
                    before.ownership else Ownership.PAGE
                current = Snapshot(WeakReference(actual), WeakReference(a), vid, true, epoch,kind)
                UiWorkBudget.episodeConfirmed(actual,vid)
                FeatureFaultGuard.run("continuity-handoff") {
                    PlaybackCoordinator.onConfirmedReplacement(before?.engine?.get(),before?.owner?.get(),
                        actual,a,before?.videoId)
                }
                LogUtil.info("播放会话: confirmed generation=$epoch page=" + a.javaClass.simpleName +
                    " engine=" + System.identityHashCode(actual))
                emit(actual, "play", a)
            }
            check()
            // One outstanding retry per play request; superseded requests
            // stop before allocating another timer. Native callbacks can
            // confirm earlier and invalidate this request by serial.
            // Native onPlaybackStateChanged/render callbacks are primary.
            // Slow polling remains only while the exact request is pending.
            val delays=longArrayOf(180L,420L,900L,2000L)
            fun schedule(index:Int) {
                if(ticket!=serial)return
                if(index>=delays.size) {
                    clearPending()
                    return
                }
                val task=Runnable {
                    if(pending!==request || ticket!=serial)return@Runnable
                    request.confirmation=null
                    check();schedule(index+1)
                }
                request.confirmation=task
                main.postDelayed(task,delays[index])
            }
            schedule(0)
            return
        }
        if(action!="pause" && action!="stop" && action!="releaseAsync" && action!="release")return
        if (pending?.engine?.get() === candidate) {
            advanceSerial()
            clearPending()
        }
        val active = current ?: return
        if (active.engine.get() !== candidate) return
        if ((action=="pause" || action=="stop" || action.startsWith("release")) &&
            active.owner.get()?.hasWindowFocus()==true)
            UiWorkBudget.navigation("active-engine-"+action)
        if (action.startsWith("release")) {
            // Keep optional UI work out of the old-release/new-play gap.
            current = null
        } else current = active.copy(playing = false)
        if (action != "pause" || active.playing)
            emit(candidate, action, active.owner.get())
    }

    fun observeVerifiedCallback(candidate: Any?, event: String, foreground: () -> Activity?,
                                emit: (Any, String, Activity?) -> Unit,controllerPlaying:Boolean=false) {
        if (candidate == null || !isEngine(candidate)) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val ref = WeakReference(candidate)
            main.post { ref.get()?.let { observeVerifiedCallback(it,event,foreground,emit,controllerPlaying) } }
            return
        }
        if (NativeSeriesMiniBridge.audioOwned(candidate) && playing(candidate)) {
            confirmTransferred(candidate,emit)
            return
        }
        val active = current
        val known = active?.engine?.get() === candidate
        val requested = pending?.engine?.get() === candidate
        // The verified VideoController state callback was formerly a second
        // hook. Accept its playing evidence here, but not a stray render/preload.
        val front=foreground()
        if(!known && !requested && (!controllerPlaying || !player(front,candidate)))return
        val activity=if(requested)pending?.owner?.get() else if(known)active?.owner?.get() else front
        val state=state(candidate)
        if (state == 1) {
            LogUtil.incr("nativeVerifiedStatePlaying")
            observe(candidate, "play", activity, foreground, emit)
        } else if (state == 2 && known && active?.playing == true &&
            event == "onPlaybackStateChanged") {
            LogUtil.incr("nativeVerifiedStatePaused")
            observe(candidate, "pause", activity, foreground, emit)
        }
    }

    fun onDestroyed(activity: Activity?) {
        if (activity == null) return
        if (pending?.owner?.get() === activity) {
            advanceSerial()
            clearPending()
        }
        // A live audio engine may outlive its Activity; do not release it.
        if (current?.owner?.get() === activity)
            LogUtil.info("播放会话: 原页面销毁，等待原生引擎释放")
    }
}

/** Pure identity check shared by all confirmed-session consumers. */
internal object ConfirmedVideoIdentity {
    fun matches(committed:String?,observed:String?):Boolean=committed==observed
    fun generation(previous:Any?,previousVideo:String?,previousGeneration:Long?,next:Any,nextVideo:String?,serial:Long):Long =
        if(previous===next && nextVideo!=null && previousVideo==nextVideo && previousGeneration!=null)
            previousGeneration else serial
}
