package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.LogUtil

/** Ordered event fanout, not another playback state cache. */
internal object PlaybackEventHub {
    private fun timed(route:String,action:()->Unit) {
        val started=android.os.SystemClock.uptimeMillis()
        try { FeatureFaultGuard.run(route,action) }
        finally { UiWorkBudget.record("playback-event:"+route,started) }
    }
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    private data class UiRefresh(val owner:java.lang.ref.WeakReference<Activity>,val generation:Long)
    private var pendingUi:UiRefresh?=null
    private val uiRefresh=Runnable {
        val request=pendingUi ?: return@Runnable
        pendingUi=null
        val a=request.owner.get() ?: return@Runnable
        if(a.isFinishing || a.isDestroyed || !a.hasWindowFocus() ||
            request.generation!=NativePlaybackSession.generation())return@Runnable
        timed("timeline-event") { PlayerTimelineOverlay.onPlaybackEvent(a) }
        timed("series-episode-label-event") { SeriesEpisodeLabel.onPlaybackEvent(a) }
    }
    private fun queueUi(activity:Activity?,generation:Long) {
        if(activity==null || generation!=NativePlaybackSession.generation())return
        pendingUi=UiRefresh(java.lang.ref.WeakReference(activity),generation)
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.TIMELINE_LABEL,32L,uiRefresh)
    }
    private val router=PlaybackEventRouter<PlaybackEvent>(
        PlaybackEvent::current,
        { it.kind.terminal },::timed)
    private fun port(id:String,accept:(PlaybackEvent)->Boolean={true},effect:(PlaybackEvent)->Unit)=
        PlaybackEventRouter.Port(id,accept,effect)
    private val ports=listOf(
        port("playback-invalidate") { e->
            if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())SeriesExitContext.playback(e)
            PlaybackDisplaySnapshot.invalidate()
            PlaybackTransport.onRecoveryPlaybackEvent(e.engine)
            if(e.kind!=PlaybackEventKind.PAUSE)EpisodeNavigator.invalidateControls()
        },
        port("quality-release",{it.kind==PlaybackEventKind.RELEASE}) { NativePlaybackQuality.onReleased(it.engine) },
        port("quality-confirmed-play",{it.kind==PlaybackEventKind.PLAY}) { NativePlaybackQuality.onPlaying(it.engine) },
        port("fill-confirmed-play",{it.kind==PlaybackEventKind.PLAY}) { VideoFillController.refreshLater() },
        port("render-release",{it.kind==PlaybackEventKind.RELEASE}) { NativeVideoHostBridge.cancelVerification(it.engine) },
        port("media-session-capture") { MediaMetadataRepository.onPlaybackEvent(it) },
        port("episode-confirmation",{it.kind==PlaybackEventKind.PLAY}) { EpisodeNavigator.onPlaybackEvent(it) },
        port("continuity-observer") { InAppPlaybackContinuity.observeEngine(it.engine,it.action,it.owner) },
        port("mini-manager-observer") { NativeSeriesMiniBridge.onConfirmedEngine(it.engine,it.action) },
        port("mini-view-observer") { InAppMiniPlayer.onPlaybackEvent(it) },
        port("display-refresh") { e->
            if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())queueUi(e.owner,e.generation)
            else main.post { queueUi(e.owner,e.generation) }
        },
        port("audio-bar-event") { InAppAudioBar.onEngine(it.engine,it.action) },
        port("media-observer") { SystemMediaBridge.onNativeEngineCommand(it.engine,it.action) },
        port("audio-coordinator") { e->
            if(e.kind==PlaybackEventKind.PLAY)AudioFocusCoordinator.onPlaying(e.engine,e.owner)
            else AudioFocusCoordinator.onEngineEnded(e.engine,e.action)
        }
    )
    /** Model changes use the common display event boundary. */
    fun metadataChanged() {
        timed("metadata-media-refresh") { SystemMediaBridge.onNativeSeriesMetadataAvailable() }
        timed("metadata-audio-bar-refresh") { InAppAudioBar.refresh() }
        timed("metadata-mini-refresh") { InAppMiniPlayer.refreshVisibleMedia() }
    }
    fun publish(event:PlaybackEvent) {
        LogUtil.info("播放事件 generation="+event.generation+
            " engine="+System.identityHashCode(event.engine)+" action="+event.action+" owner="+NativePlaybackSession.ownership())
        router.dispatch(event,ports,PlaybackEvent::terminalCurrent)
    }
    private data class Lifecycle(val owner:Activity?,val preserveBackground:Boolean=false)
    private fun lifecyclePort(id:String,scoped:Boolean=false,effect:(Lifecycle)->Unit)=
        LifecyclePortRouter.Port(id,scoped,effect)
    private val lifecycleResume=listOf(
        lifecyclePort("lifecycle-resume-invalidate") {
            EpisodeNavigator.invalidateControls();PlaybackDisplaySnapshot.invalidate()
        },
        lifecyclePort("timeline-resume") { PlayerTimelineOverlay.resume(requireNotNull(it.owner)) },
        lifecyclePort("series-episode-label-resume") { SeriesEpisodeLabel.resume(requireNotNull(it.owner)) },
        lifecyclePort("lifecycle-process-resume") { PlaybackCoordinator.onActivityResumed(it.preserveBackground) },
        lifecyclePort("lifecycle-media-resume") { SystemMediaBridge.onActivityResumed(it.owner,it.preserveBackground) },
        lifecyclePort("lifecycle-continuity-resume") { if(!it.preserveBackground)InAppPlaybackContinuity.onResumed(it.owner) },
        lifecyclePort("lifecycle-manager-resume") { if(!it.preserveBackground)NativeSeriesMiniBridge.onResumed(requireNotNull(it.owner)) },
        lifecyclePort("audio-bar-resume") { if(!it.preserveBackground)InAppAudioBar.onResumed(requireNotNull(it.owner)) }
    )
    private val lifecyclePause=listOf(
        lifecyclePort("lifecycle-media-pause") { SystemMediaBridge.onActivityPaused(it.owner) },
        lifecyclePort("timeline-pause",scoped=true) { PlayerTimelineOverlay.leave(it.owner) },
        lifecyclePort("series-episode-label-pause",scoped=true) { SeriesEpisodeLabel.leave(it.owner) },
        lifecyclePort("lifecycle-continuity-pause") { InAppPlaybackContinuity.beforeActivityPause(it.owner) },
        lifecyclePort("lifecycle-process-pause") { PlaybackCoordinator.onActivityPaused(it.owner) },
        lifecyclePort("lifecycle-background-pause") { BackgroundSeriesTransitionGuard.onActivityPaused(it.owner) }
    )
    private val lifecycleStopping=listOf(
        lifecyclePort("lifecycle-media-stop") { SystemMediaBridge.onActivityStopped(it.owner) },
        lifecyclePort("audio-bar-stop",scoped=true) { InAppAudioBar.onStopped(it.owner) }
    )
    private val lifecycleStopped=listOf(
        lifecyclePort("lifecycle-process-stop",scoped=true) { PlaybackCoordinator.onActivityStopped(it.owner) },
        lifecyclePort("visibility-stop") { PlayerVisibilityController.wake() },
        lifecyclePort("lifecycle-background-stop") { BackgroundSeriesTransitionGuard.onActivityStopped(it.owner) }
    )
    private val lifecycleLeave=listOf(
        lifecyclePort("lifecycle-media-leave") { SystemMediaBridge.onUserLeave(it.owner) },
        lifecyclePort("audio-bar-leave") { InAppAudioBar.hideWindow() },
        lifecyclePort("lifecycle-continuity-leave") { InAppPlaybackContinuity.onUserLeave(it.owner) },
        lifecyclePort("lifecycle-background-leave") { BackgroundSeriesTransitionGuard.onUserLeaveHint(it.owner) }
    )
    private val lifecycleDestroy=listOf(
        lifecyclePort("episode-navigation-destroy",true) { EpisodeNavigator.onActivityDestroyed(requireNotNull(it.owner)) },
        lifecyclePort("lifecycle-ui-refresh-destroy",true) {
            if(pendingUi?.owner?.get()===it.owner) {
                RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_LABEL);pendingUi=null
            }
        },
        lifecyclePort("timeline-destroy",true) { PlayerTimelineOverlay.leave(it.owner) },
        lifecyclePort("series-episode-label-destroy",true) { SeriesEpisodeLabel.leave(it.owner) },
        lifecyclePort("lifecycle-display-destroy",true) { VideoPresentationCoordinator.activityDestroyed(requireNotNull(it.owner)) },
        lifecyclePort("lifecycle-media-destroy",true) { SystemMediaBridge.onActivityDestroyed(it.owner) },
        lifecyclePort("lifecycle-process-destroy",true) { PlaybackCoordinator.onActivityDestroyed(it.owner) },
        lifecyclePort("lifecycle-background-destroy",true) { BackgroundSeriesTransitionGuard.onDestroyed(requireNotNull(it.owner)) },
        lifecyclePort("lifecycle-navigation-destroy",true) { SeriesExitContext.destroyed(requireNotNull(it.owner)) },
        lifecyclePort("lifecycle-session-destroy",true) { NativePlaybackSession.onDestroyed(it.owner) }
    )
    private fun route(a:Activity?,ports:List<LifecyclePortRouter.Port<Lifecycle>>,valid:()->Boolean,preserve:Boolean=false) {
        if(a==null)return
        LifecyclePortRouter.dispatch(Lifecycle(a,preserve),ports,valid,::timed)
    }
    fun resumed(a:Activity,preserveBackground:Boolean,valid:()->Boolean)=route(a,lifecycleResume,valid,preserveBackground)
    fun pausing(a:Activity?,valid:()->Boolean)=route(a,lifecyclePause,valid)
    fun stopping(a:Activity?,valid:()->Boolean)=route(a,lifecycleStopping,valid)
    fun stopped(a:Activity?,valid:()->Boolean)=route(a,lifecycleStopped,valid)
    fun userLeave(a:Activity?,valid:()->Boolean)=route(a,lifecycleLeave,valid)
    fun destroyed(a:Activity)=route(a,lifecycleDestroy,{false})
}
