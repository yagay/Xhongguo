package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** One checked transport entry for module-owned requests. Native callbacks,
 * not a successful reflection invocation, confirm playback. */
internal object PlaybackTransport {
    enum class Reason { MINI, AUDIO_BAR, MEDIA, INTERRUPTION, RECOVERY, HANDOFF, BACKGROUND, GESTURE }
    private val executing = ThreadLocal<Boolean>()
    fun inProgress() = executing.get() == true
    fun authoritative()=true
    fun current():Any? {
        val confirmed=NativePlaybackSession.engine()
        if(confirmed!=null) {
            // During native manager handoff do not send a command to a retired decoder.
            if(NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER &&
                NativeSeriesMiniBridge.managerEngine()!==confirmed)return null
            return confirmed
        }
        return null
    }
    /** Automatic actions capture the exact decoder, video, generation and user
     * epoch before scheduling. A later explicit user action invalidates them. */
    data class Ticket(val engine:java.lang.ref.WeakReference<Any>,val videoId:String?,val generation:Long,val userEpoch:Long)
    fun ticket(engine:Any?):Ticket? {
        if(engine==null || current()!==engine)return null
        val id=NativePlaybackSession.identity(engine) ?: return null
        if(id.videoId==null)return null
        return Ticket(java.lang.ref.WeakReference(engine),id.videoId,
            id.generation,PlaybackCoordinator.gate.epoch())
    }
    fun sameTicket(a:Ticket,b:Ticket):Boolean =
        a.engine.get()?.let { it===b.engine.get() }==true &&
            a.videoId==b.videoId && a.generation==b.generation && a.userEpoch==b.userEpoch
    private val recoveryDispatch=RecoveryCommandReservation<Ticket>()
    private val recoveryConfirmation=RecoveryCommandReservation<Ticket>()
    private val audioRecovery=java.util.concurrent.atomic.AtomicReference<RecoveryCommandReservation.Attempt<Ticket>?>()
    private val backgroundRecovery=java.util.concurrent.atomic.AtomicReference<RecoveryCommandReservation.Attempt<Ticket>?>()
    private val recoveryHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private fun retireStaleBackgroundRecovery() {
        val attempt=backgroundRecovery.get() ?: return
        if(!valid(attempt.ticket))finishRecovery(attempt)
    }
    fun onRecoveryPlaybackEvent(engine:Any) {
        val attempt=backgroundRecovery.get() ?: return
        if(!valid(attempt.ticket) || (attempt.ticket.engine.get()===engine && NativePlaybackSession.playing(engine)))
            finishRecovery(attempt)
    }
    fun reserveRecovery(ticket:Ticket):RecoveryCommandReservation.Attempt<Ticket>? {
        retireStaleBackgroundRecovery()
        if(!valid(ticket))return null
        val attempt=recoveryConfirmation.reserve(ticket) ?: return null
        audioRecovery.set(attempt)
        return attempt
    }
    fun ownsRecovery(attempt:RecoveryCommandReservation.Attempt<Ticket>)=recoveryConfirmation.ownsAttempt(attempt)
    fun finishRecovery(attempt:RecoveryCommandReservation.Attempt<Ticket>):Boolean {
        audioRecovery.compareAndSet(attempt,null)
        backgroundRecovery.compareAndSet(attempt,null)
        return recoveryConfirmation.completeAttempt(attempt)
    }
    fun cancelRecoveryConfirmation() {
        audioRecovery.getAndSet(null)?.let { recoveryConfirmation.completeAttempt(it) }
    }
    /** All automatic recovery callers must carry the original authorization. */
    fun recover(ticket:Ticket?,confirmation:RecoveryCommandReservation.Attempt<Ticket>?=null):Boolean {
        val t=ticket ?: return false
        val engine=t.engine.get() ?: return false
        if(!valid(t) || !PlaybackCoordinator.permitsAutomaticPlayback())return false
        if(confirmation!=null && (confirmation.ticket!==t || !ownsRecovery(confirmation)))return false
        retireStaleBackgroundRecovery()
        // Both routes reserve confirmation, but the audio coordinator owns its
        // longer verification policy. Background holds until native play or timeout.
        val owned=confirmation ?: recoveryConfirmation.reserve(t) ?: return false
        if(confirmation==null)backgroundRecovery.set(owned)
        val attempt=recoveryDispatch.reserve(t)
        if(attempt==null) {
            if(confirmation==null)finishRecovery(owned)
            return false
        }
        var sent=false
        try {
            sent=if(!valid(t) || !ownsRecovery(owned))false
                else if(NativePlaybackSession.playing(engine))valid(t) && PlaybackCoordinator.permitsAutomaticPlayback()
                else sendChecked(engine,true,Reason.RECOVERY,t)
            return sent
        } finally {
            recoveryDispatch.completeAttempt(attempt)
            if(confirmation==null) {
                if(!sent || !valid(t) || NativePlaybackSession.playing(engine))finishRecovery(owned)
                else if(ownsRecovery(owned)) {
                    if(!recoveryHandler.postDelayed({ finishRecovery(owned) },1200L))finishRecovery(owned)
                }
            }
        }
    }
    fun valid(ticket:Ticket?):Boolean {
        val engine=ticket?.engine?.get() ?: return false
        if(current()!==engine || ticket.userEpoch!=PlaybackCoordinator.gate.epoch())return false
        return NativePlaybackSession.matches(engine,engine,ticket.videoId,ticket.generation)
    }
    /** A single command boundary for the current decoder. The native page
     * and manager are the two implementation ports, not command authorities. */
    internal fun episodeRejected(reason:String):Boolean {
        LogUtil.info("系统媒体切集: rejected reason="+reason+
            " blockers="+PlaybackCoordinator.gate.description())
        LogUtil.incr("systemMediaEpisodeCommandRejected")
        return false
    }
    /** Explicit previous/next is not an automatic recovery command. A HOLD
     * can be cleared only after the target is verified and normal user-play
     * authorization succeeds. Real audio interruptions remain blocking. */
    fun episodeAllowed(userInitiated:Boolean):Boolean =
        !AudioFocusCoordinator.blocksEpisodeNavigation() &&
            (userInitiated || PlaybackCoordinator.permitsAutomaticPlayback())

    fun authorizeEpisode(identity:NativePlaybackSession.Identity,userInitiated:Boolean):Boolean {
        if(current()!==identity.engine || !PlaybackDisplaySnapshot.valid(identity) ||
            !episodeAllowed(userInitiated))return episodeRejected("authorization-changed")
        if(PlaybackCoordinator.permitsAutomaticPlayback())return true
        if(!userInitiated || PlaybackCoordinator.gate.hardBlocked())
            return episodeRejected("automatic-playback-blocked")
        if(!AudioFocusCoordinator.userPlayAllowed())
            return episodeRejected("user-play-authorization-denied")
        return (current()===identity.engine && PlaybackDisplaySnapshot.valid(identity) &&
            PlaybackCoordinator.permitsAutomaticPlayback()) || episodeRejected("authorization-stale")
    }

    fun navigate(engine:Any?,owner:android.app.Activity?,direction:Int,userInitiated:Boolean=true):Boolean {
        if(engine==null)return episodeRejected("no-engine")
        if(current()!==engine)return episodeRejected("stale-engine")
        if(NativePlaybackSession.identity(engine)==null)return episodeRejected("unconfirmed-engine")
        if(direction !in setOf(-1,1))return episodeRejected("invalid-direction")
        if(!episodeAllowed(userInitiated))return episodeRejected("audio-or-automatic-blocker")
        val accepted=EpisodeNavigator.dispatch(direction,owner,engine,userInitiated)
        if(accepted && userInitiated)PlaybackCoordinator.gate.userAction()
        return accepted
    }
    fun seek(engine:Any?,position:Long,legacyDuration:Long=-1L):Boolean {
        if(engine==null || current()!==engine || NativePlaybackSession.identity(engine)==null || AudioFocusCoordinator.blocksEpisodeNavigation())return false
        val authorization=ticket(engine) ?: return false
        val duration=PlaybackTimelineProvider.read(engine)?.duration ?: return false
        val method=PlaybackSdkContract.seek(engine.javaClass) ?: return false
        val target=position.coerceIn(0L,duration).toInt()
        if(!valid(authorization))return false
        return runCatching {
            if(method.parameterCount==2) {
                val type=method.parameterTypes[1]
                val listener=java.lang.reflect.Proxy.newProxyInstance(type.classLoader,arrayOf(type)) { _,callback,args->
                    if(callback.name=="onCompletion")LogUtil.incr("nativeSeekCompletion")
                    null
                }
                if(!valid(authorization))return@runCatching false
                method.invoke(engine,target,listener)
            } else method.invoke(engine,target)
            // A native callback may already have started the next session.
            if(valid(authorization))PlaybackCoordinator.gate.userAction()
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
                if(current()===engine || NativeSeriesMiniBridge.ownsEngine(engine) ||
                    (successor!=null && current()!==successor) ||
                    (videoId!=null && NativePlaybackSession.videoId(engine)!=videoId) ||
                    (actual!==engine && NativePlaybackSession.boundEngine(actual)!==engine))return@withOldEngine false
                method.invoke(actual);true
            }
        }.getOrDefault(false)
    }
    private class CommandIdentity(val engine:Any,val videoId:String?,val confirmed:NativePlaybackSession.Identity)
    private fun commandIdentity(engine:Any):CommandIdentity? {
        if(current()!==engine)return null
        val confirmed=NativePlaybackSession.identity(engine) ?: return null
        return CommandIdentity(engine,confirmed.videoId,confirmed)
            .takeIf { commandCurrent(it) }
    }
    private fun commandCurrent(command:CommandIdentity):Boolean {
        if(current()!==command.engine)return false
        val confirmed=command.confirmed
        return PlaybackDisplaySnapshot.valid(confirmed)
    }
    fun toggle(engine:Any,reason:Reason):Boolean {
        val before=commandIdentity(engine) ?: return false
        val play=!NativePlaybackSession.playing(engine)
        return commandCurrent(before) && user(engine,play,reason)
    }
    /** Explicit foreground command. A stale global session must never select
     * the target. Re-read the active wrapper after audio focus callbacks. */
    fun landscapeUser(owner:android.app.Activity,target:LandscapePlaybackTarget.Target):Boolean {
        val play=target.state==2
        if(inProgress() || !NativePlaybackSession.permitsLandscapeGesture(target.engine))return false
        if(play) {
            if(!AudioFocusCoordinator.userPlayAllowed() || !PlaybackCoordinator.permitsAutomaticPlayback())return false
        } else AudioFocusCoordinator.userPaused()
        val live=LandscapePlaybackTarget.read(owner) ?:return false
        if(!target.same(live) || live.state!=target.state ||
            !NativePlaybackSession.permitsLandscapeGesture(live.engine))return false
        val prior=executing.get()
        executing.set(true)
        return try {
            PlaybackTimelineProvider.invalidate()
            EpisodeNavigator.invalidateControls()
            live.action.invoke(live.wrapper)
            LogUtil.info("横屏双击 原生控制 play=$play sessionMatch=${NativePlaybackSession.currentFor(owner)===live.engine}")
            true
        } catch(e:Throwable) {
            LogUtil.warn("横屏双击 原生控制失败 "+e.javaClass.simpleName)
            false
        } finally {
            PlaybackTimelineProvider.invalidate()
            if(prior==null)executing.remove() else executing.set(prior)
        }
    }
    fun user(engine:Any,play:Boolean,reason:Reason):Boolean {
        val before=commandIdentity(engine) ?: return false
        if (play) { if (!AudioFocusCoordinator.userPlayAllowed()) return false }
        else AudioFocusCoordinator.userPaused()
        // Focus acquisition/release can call back into native playback. The
        // user action itself changes the epoch; compare the original video
        // and owner independently before issuing the command.
        if(!commandCurrent(before))return false
        return send(engine,play,reason)
    }
    fun send(engine:Any,play:Boolean,reason:Reason):Boolean = sendChecked(engine,play,reason,null)
    private fun sendChecked(engine:Any,play:Boolean,reason:Reason,expected:Ticket?):Boolean {
        if(expected!=null && !valid(expected))return false
        if (current() !== engine || NativePlaybackSession.identity(engine)==null ||
            !NativePlaybackSession.isEngine(engine) ||
            NativeMetadataAccess.call(engine,"isReleased")==true) return false
        if (play && !PlaybackCoordinator.permitsAutomaticPlayback()) return false
        val authorization=commandIdentity(engine) ?: return false
        val epoch=PlaybackCoordinator.gate.epoch()
        fun stillCurrent()=commandCurrent(authorization) && PlaybackCoordinator.gate.epoch()==epoch &&
            (expected==null || valid(expected)) && (!play || PlaybackCoordinator.permitsAutomaticPlayback())
        PlaybackTimelineProvider.invalidate()
        EpisodeNavigator.invalidateControls()
        val prior=executing.get()
        executing.set(true)
        return try {
            if(!stillCurrent())return false
            val ok = if (NativeSeriesMiniBridge.audioOwned(engine))
                NativeSeriesMiniBridge.managerTransport(engine,play)
            else {
                val method=ContractResolver.method(engine.javaClass,if(play)"play" else "pause","void")
                    ?.takeIf { HookBindingAudit.instanceVoid(it) } ?: return false
                if(!stillCurrent())return false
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
