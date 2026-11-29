package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** One checked transport entry for module-owned requests. Native callbacks,
 * not a successful reflection invocation, confirm playback. */
internal object PlaybackTransport {
    enum class Reason { MINI, AUDIO_BAR, MEDIA, INTERRUPTION, RECOVERY }
    private val executing = ThreadLocal<Boolean>()
    fun inProgress() = executing.get() == true
    @Volatile private var confirmedAuthority=false
    fun configureAuthority(universal:Boolean) { confirmedAuthority=universal }
    fun authoritative()=confirmedAuthority
    fun current():Any? {
        val confirmed=NativePlaybackSession.engine()
        if(confirmed!=null)return confirmed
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
    fun user(engine:Any,play:Boolean,reason:Reason):Boolean {
        if (current() !== engine) return false
        if (play) { if (!AudioFocusCoordinator.userPlayAllowed()) return false }
        else AudioFocusCoordinator.userPaused()
        return send(engine,play,reason)
    }
    fun send(engine:Any,play:Boolean,reason:Reason):Boolean {
        if (current() !== engine || !NativePlaybackSession.isEngine(engine) ||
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
