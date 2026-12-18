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
    private val main = Handler(Looper.getMainLooper())
    enum class Ownership { PAGE, SHARED_ADAPTER, AUDIO_MANAGER }
    private val core=PlaybackStateCore<Activity,Ownership>(Ownership.PAGE)
    private val current get()=core.current
    private val pending get()=core.pending
    private val verification=EpochTaskGroup(main)
    fun permitsLandscapeGesture(engine:Any):Boolean {
        if(ownership()==Ownership.AUDIO_MANAGER || NativeSeriesMiniBridge.audioOwned(engine))return false
        val request=pending ?:return true
        return request.engine.get()===engine && request.videoId==videoId(engine)
    }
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

    fun reconcileLandscape(activity:Activity,source:String,emit:(Any,String,Activity?)->Unit) {
        if(Looper.myLooper()!=Looper.getMainLooper() || !LandscapePlaybackControls.isLandscape(activity) ||
            !activity.hasWindowFocus() || activity.isDestroyed || activity.isFinishing ||
            activity.isInPictureInPictureMode || pending!=null)return
        val before=current ?:return
        if(before.ownership==Ownership.AUDIO_MANAGER)return
        val candidate=before.engine.get() ?:return
        val root=activity.window.peekDecorView() ?:return
        val explicit=source=="double-tap"
        if(before.videoId==null && !explicit)return
        val video=videoId(candidate)
        if(before.owner.get()===activity && (before.videoId!=null || video==null))return
        if(before.videoId==null && video!=null)
            NativeHostContractResolver.refreshLateVideo(activity,candidate,before.generation)
        val visible=NativeHostContractResolver.uniqueVisibleEngine(activity,root)
        val actual=state(candidate)
        if(visible!==candidate || videoId(candidate)!=video || !activity.hasWindowFocus()) {
            if(explicit)LogUtil.info("横屏双击 画面校验失败 visible=${visible!=null} same=${visible===candidate} committedVid=${before.videoId!=null} liveVid=${video!=null} state=$actual")
            return
        }
        val change=if(before.videoId==null && explicit)
            core.bindUnidentifiedGesture(before,candidate,activity,video,actual)
        else core.reownVisible(before,candidate,activity,video,actual)
        if(change==null) {
            if(explicit)LogUtil.info("横屏双击 会话校验失败 sameVid=${before.videoId==video} state=$actual")
            return
        }
        LogUtil.info("横屏双击 会话归属已校正 source=$source generation=${change.after?.generation} state=$actual committedVid=${before.videoId!=null} liveVid=${video!=null}")
        if(change.after?.playing==true)emit(candidate,"play",activity)
        else if(before.playing)emit(candidate,"pause",activity)
    }

    /** Native Y4 already transferred ownership. Do not adopt preloads. */
    fun confirmSharedOwner(candidate: Any, activity: Activity,
                           emit: (Any,String,Activity?) -> Unit): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || activity.isDestroyed || activity.isFinishing) return false
        val landscape=NativeBusinessResolver.isLandscapePage(activity.javaClass)
        if(!landscape && NativeBusinessResolver.knownPage(activity.javaClass)==NativeBusinessResolver.Page.UNKNOWN)return false
        val before = current ?: return false
        if (before.engine.get() !== candidate || !isEngine(candidate) ||
            NativeMetadataAccess.call(candidate,"isReleased") == true) return false
        // The verified adapter's successful restore is authoritative, but
        // a reused decoder with a different VID cannot inherit this session.
        if(landscape && (before.videoId.isNullOrBlank() || before.videoId!=videoId(candidate))) {
            LogUtil.info("横屏会话: shared restore rejected because VID changed or missing")
            return false
        }
        if (before.owner.get() === activity && before.ownership != Ownership.AUDIO_MANAGER) return true
        if (!NativeSeriesMiniBridge.onSharedAdapterReturn(candidate)) return false
        verification.cancel()
        val actual=playing(candidate)
        core.reown(candidate,activity,actual,Ownership.SHARED_ADAPTER) ?: return false
        LogUtil.incr("nativeSharedSessionOwnerChanged")
        LogUtil.info("播放会话: 官方共享所有权转移 generation=" + before.generation +
            " page=" + activity.javaClass.simpleName + " engine=" + System.identityHashCode(candidate) +
            " playing=$actual")
        if (actual) emit(candidate,"play",activity)
        else if (before.playing) emit(candidate,"pause",activity)
        return true
    }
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
    fun ownsForRetirement(activity:Activity,engine:Any?)=core.ownsForRetirement(activity,engine)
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
    /** The committed record changes even for pause/play on the same VID. */
    fun eventRevision(engine:Any):Any?=current?.takeIf { it.engine.get()===engine }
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
        verification.cancel()
        val change=core.transfer(candidate,null,vid,Ownership.AUDIO_MANAGER) ?: return
        val epoch=change.after?.generation ?: return
        FeatureFaultGuard.run("continuity-handoff") {
            PlaybackCoordinator.onConfirmedReplacement(before?.engine?.get(),before?.owner?.get(),
                candidate,null,before?.videoId)
        }
        LogUtil.info("播放会话: 官方音频管理器确认 generation=$epoch")
        emit(candidate,"play",null)
    }

    /** Snapshot a terminal call before native dispatch. A nested native call
     * may commit a different video on the same physical decoder. A stale
     * pause/release must not retire that replacement or cancel its request. */
    data class TerminalObservation internal constructor(
        val engine:WeakReference<Any>,
        val record:PlaybackStateCore.Record<Activity,Ownership>?,
        val request:PlaybackStateCore.Request<Activity>?)
    fun captureTerminal(candidate:Any?,action:String):TerminalObservation? {
        if(candidate==null || action !in setOf("pause","stop","releaseAsync","release"))return null
        return TerminalObservation(WeakReference(candidate),
            current?.takeIf { it.engine.get()===candidate },pending?.takeIf { it.engine.get()===candidate })
    }
    private fun terminalCurrent(stamp:TerminalObservation,candidate:Any):Boolean =
        stamp.engine.get()===candidate && NativeCallbackRevision.same(stamp.record,
            current?.takeIf { it.engine.get()===candidate },stamp.request,pending?.takeIf { it.engine.get()===candidate })

    private fun player(a: Activity?, engine: Any? = null):Boolean {
        if(a!=null && NativeBusinessResolver.isLandscapePage(a.javaClass)) {
            // Only the native restore or an actual bound renderer authorizes
            // landscape ownership. A foreground Activity alone is insufficient.
            if(a.isDestroyed || a.isFinishing || a.isInPictureInPictureMode || engine==null)return false
            return NativeHostContractResolver.verifiedRenderer(a,engine)!=null
        }
        return NativeBusinessResolver.page(a,engine)!=NativeBusinessResolver.Page.UNKNOWN
    }

    fun observe(candidate: Any?, action: String, activity: Activity?,
                foreground: () -> Activity?,
                emit: (Any, String, Activity?) -> Unit,terminal:TerminalObservation?=null) {
        if (!isEngine(candidate) || candidate == null) return
        val stamp=terminal ?: captureTerminal(candidate,action)
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val ref=WeakReference(candidate)
            val page=WeakReference(activity)
            val before=current
            val request=pending
            val vid=if(stamp==null)videoId(candidate) else null
            main.post {
                val actual=ref.get() ?: return@post
                if(stamp!=null) {
                    if(!terminalCurrent(stamp,actual))return@post
                } else if(!NativeCallbackRevision.same(before,current,request,pending) || videoId(actual)!=vid)return@post
                observe(actual,action,page.get(),foreground,emit,stamp)
            }
            return
        }
        if(stamp!=null && !terminalCurrent(stamp,candidate)) {
            com.yagay.xhongguo.FeatureTrace.featureBatched("system_media_playback",
                com.yagay.xhongguo.FeatureTrace.Stage.BLOCKED,"retired native terminal callback","native-transport-stale")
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
            val outstanding=pending
            if(outstanding?.engine?.get()===candidate && outstanding.owner.get()===page &&
                outstanding.videoId==id && !playing(candidate))return
            UiWorkBudget.episodeRequested(candidate,id,previous?.engine?.get(),previous?.videoId)
            verification.cancel()
            val request=core.request(candidate,page,id)
            fun check():Boolean {
                if(!core.matches(request))return true
                val actual=request.engine.get() ?: return false
                val a=request.owner.get() ?: return false
                if(!player(a,actual))return false
                val front=foreground()
                if(front!==a && (engine()!==actual || player(front,actual)))return false
                if(!playing(actual))return false
                val vid=videoId(actual)
                val change=core.confirm(request,vid)
                verification.cancel()
                if(change==null)return true
                val before=change.before
                val epoch=change.after?.generation ?: return true
                UiWorkBudget.episodeConfirmed(actual,vid)
                FeatureFaultGuard.run("continuity-handoff") {
                    PlaybackCoordinator.onConfirmedReplacement(before?.engine?.get(),before?.owner?.get(),
                        actual,a,before?.videoId)
                }
                LogUtil.info("播放会话: confirmed generation=$epoch page="+a.javaClass.simpleName+
                    " engine="+System.identityHashCode(actual))
                emit(actual,"play",a)
                return true
            }
            val delays=longArrayOf(180L,420L,900L,2000L)
            fun attempt(index:Int) {
                if(check())return
                if(index>=delays.size) { core.cancel(request);return }
                verification.postDelayed({ attempt(index+1) },delays[index])
            }
            attempt(0)
            return
        }
        if(action!="pause" && action!="stop" && action!="releaseAsync" && action!="release")return
        if(pending?.engine?.get()===candidate)verification.cancel()
        val change=core.end(candidate,action.startsWith("release")) ?: return
        val active=change.before ?: return
        if ((action=="pause" || action=="stop" || action.startsWith("release")) &&
            active.owner.get()?.hasWindowFocus()==true)
            UiWorkBudget.navigation("active-engine-"+action)
        if (action != "pause" || active.playing)
            emit(candidate, action, active.owner.get())
    }

    /** Captured before the native callback, not after nested native events. */
    data class CallbackStamp internal constructor(
        val record:PlaybackStateCore.Record<Activity,Ownership>?,
        val request:PlaybackStateCore.Request<Activity>?,val video:String?)
    fun captureCallback(candidate:Any)=CallbackStamp(current,pending,videoId(candidate))
    fun callbackCurrent(candidate:Any,stamp:CallbackStamp)=
        NativeCallbackRevision.same(stamp.record,current,stamp.request,pending) && videoId(candidate)==stamp.video

    fun observeVerifiedCallback(candidate: Any?, event: String, foreground: () -> Activity?,
                                emit: (Any, String, Activity?) -> Unit,controllerPlaying:Boolean=false) {
        if (candidate == null || !isEngine(candidate)) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val ref=WeakReference(candidate)
            val before=current
            val request=pending
            val vid=videoId(candidate)
            main.post {
                val actual=ref.get() ?: return@post
                if(!NativeCallbackRevision.same(before,current,request,pending) || videoId(actual)!=vid)return@post
                observeVerifiedCallback(actual,event,foreground,emit,controllerPlaying)
            }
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
        val landscapeFront=front?.takeIf { NativeBusinessResolver.isLandscapePage(it.javaClass) &&
            it.hasWindowFocus() && player(it,candidate) }
        val activity=landscapeFront ?: if(requested)pending?.owner?.get() else if(known)active?.owner?.get() else front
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
        if(pending?.owner?.get()===activity)verification.cancel()
        core.ownerDestroyed(activity)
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
