package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** One checked transport entry for module-owned requests. Native callbacks,
 * not a successful reflection invocation, confirm playback. */
internal object PlaybackTransport {
    enum class Reason { MINI, AUDIO_BAR, MEDIA, INTERRUPTION, RECOVERY, HANDOFF, BACKGROUND }
    private val executing = ThreadLocal<Boolean>()
    fun inProgress() = executing.get() == true
    @Volatile private var confirmedAuthority=false
    fun configureAuthority(universal:Boolean) { confirmedAuthority=universal }
    fun authoritative()=confirmedAuthority
    fun current():Any? {
        val confirmed=NativePlaybackSession.engine()
        if(confirmed!=null) {
            // During native manager handoff do not send a command to a retired decoder.
            if(NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER &&
                NativeSeriesMiniBridge.managerEngine()!==confirmed)return null
            return confirmed
        }
        if(confirmedAuthority)return null
        // Legacy playback callbacks are not a second authority for modern APKs.
        return NativeSeriesMiniBridge.managerEngine()
            ?: SystemMediaBridge.legacyTransportCandidate()?.takeIf { NativePlaybackSession.isEngine(it) }
    }
    /** Automatic actions capture the exact decoder, video, generation and user
     * epoch before scheduling. A later explicit user action invalidates them. */
    data class Ticket(val engine:java.lang.ref.WeakReference<Any>,val videoId:String?,val generation:Long,val userEpoch:Long)
    fun ticket(engine:Any?):Ticket? {
        if(engine==null || current()!==engine)return null
        val id=NativePlaybackSession.identity(engine)
        if(confirmedAuthority && (id==null || id.videoId==null))return null
        return Ticket(java.lang.ref.WeakReference(engine),id?.videoId ?: NativePlaybackSession.videoId(engine),
            id?.generation ?: -1L,PlaybackCoordinator.gate.epoch())
    }
    fun valid(ticket:Ticket?):Boolean {
        val engine=ticket?.engine?.get() ?: return false
        if(current()!==engine || ticket.userEpoch!=PlaybackCoordinator.gate.epoch())return false
        if(ticket.generation>=0)return NativePlaybackSession.matches(engine,engine,ticket.videoId,ticket.generation)
        return !confirmedAuthority && NativePlaybackSession.videoId(engine)==ticket.videoId
    }
    /** A single command boundary for the current decoder. The native page
     * and manager are the two implementation ports, not command authorities. */
    fun navigate(engine:Any?,owner:android.app.Activity?,direction:Int):Boolean {
        if(engine==null || current()!==engine || (confirmedAuthority && NativePlaybackSession.identity(engine)==null) || direction !in setOf(-1,1) ||
            !PlaybackCoordinator.permitsAutomaticPlayback() || AudioFocusCoordinator.blocksEpisodeNavigation())return false
        val accepted=EpisodeNavigator.dispatch(direction,owner,engine)
        if(accepted)PlaybackCoordinator.gate.userAction()
        return accepted
    }
    fun seek(engine:Any?,position:Long,legacyDuration:Long=-1L):Boolean {
        if(engine==null || current()!==engine || (confirmedAuthority && NativePlaybackSession.identity(engine)==null) || AudioFocusCoordinator.blocksEpisodeNavigation())return false
        val duration=PlaybackTimelineProvider.read(engine)?.duration
            ?: legacyDuration.takeIf { !confirmedAuthority && it in 1000L..86_400_000L } ?: return false
        val method=PlaybackSdkContract.seek(engine.javaClass) ?: return false
        val target=position.coerceIn(0L,duration).toInt()
        return runCatching {
            if(method.parameterCount==2) {
                val type=method.parameterTypes[1]
                val listener=java.lang.reflect.Proxy.newProxyInstance(type.classLoader,arrayOf(type)) { _,callback,args->
                    if(callback.name=="onCompletion")LogUtil.incr("nativeSeekCompletion")
                    null
                }
                method.invoke(engine,target,listener)
            } else method.invoke(engine,target)
            PlaybackCoordinator.gate.userAction()
            PlaybackTimelineProvider.invalidate()
            true
        }.onFailure { LogUtil.warn("统一进度跳转失败 "+it.javaClass.simpleName) }.getOrDefault(false)
    }
    /** A retired engine is never treated as a current transport target.
     * Only an exact handoff may pause it; no play or seek via this port. */
    fun pauseRetired(engine:Any,wrapper:Any?=null,successor:Any?=null,videoId:String?=null):Boolean {
        if(!NativePlaybackSession.isEngine(engine) || !NativePlaybackSession.playing(engine) ||
            NativeSeriesMiniBridge.ownsEngine(engine))return false
        if(successor!=null && (successor===engine || current()!==successor))return false
        if(videoId!=null && NativePlaybackSession.videoId(engine)!=videoId)return false
        return runCatching {
            NativeTransitionContext.withOldEngine(engine) {
                val actual=wrapper?.takeIf { NativePlaybackSession.boundEngine(it)===engine } ?: engine
                val method=ContractResolver.method(actual.javaClass,"pause","void") ?: return@withOldEngine false
                method.invoke(actual);true
            }
        }.getOrDefault(false)
    }
    fun user(engine:Any,play:Boolean,reason:Reason):Boolean {
        if (current() !== engine || (confirmedAuthority && NativePlaybackSession.identity(engine)==null)) return false
        if (play) { if (!AudioFocusCoordinator.userPlayAllowed()) return false }
        else AudioFocusCoordinator.userPaused()
        return send(engine,play,reason)
    }
    fun send(engine:Any,play:Boolean,reason:Reason):Boolean {
        if (current() !== engine || (confirmedAuthority && NativePlaybackSession.identity(engine)==null) ||
            !NativePlaybackSession.isEngine(engine) ||
            NativeMetadataAccess.call(engine,"isReleased")==true) return false
        if (play && !PlaybackCoordinator.permitsAutomaticPlayback()) return false
        PlaybackTimelineProvider.invalidate()
        EpisodeNavigator.invalidateControls()
        val prior=executing.get()
        executing.set(true)
        return try {
            val ok = if (NativeSeriesMiniBridge.audioOwned(engine))
                NativeSeriesMiniBridge.managerTransport(play)
            else {
                val method=ContractResolver.method(engine.javaClass,if(play)"play" else "pause","void")
                    ?.takeIf { HookBindingAudit.instanceVoid(it) } ?: return false
                method.invoke(engine)
                true
            }
            LogUtil.info("统一播放控制 reason=$reason play=$play accepted=$ok generation="+NativePlaybackSession.generation())
            ok
        } catch(e:Throwable) {
            LogUtil.warn("统一播放控制失败 "+e.javaClass.simpleName)
            false
        } finally {
            PlaybackTimelineProvider.invalidate()
            if(prior==null) executing.remove() else executing.set(prior)
        }
    }
}
