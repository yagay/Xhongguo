package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** One checked transport entry for module-owned requests. Native callbacks,
 * not a successful reflection invocation, confirm playback. */
internal object PlaybackTransport {
    enum class Reason { MINI, AUDIO_BAR, MEDIA, INTERRUPTION, RECOVERY }
    private val executing = ThreadLocal<Boolean>()
    fun inProgress() = executing.get() == true
    fun current(): Any? = NativeSeriesMiniBridge.managerEngine()
        ?: NativePlaybackSession.engine()
        ?: SystemMediaBridge.legacyTransportCandidate()?.takeIf { NativePlaybackSession.isEngine(it) }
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
