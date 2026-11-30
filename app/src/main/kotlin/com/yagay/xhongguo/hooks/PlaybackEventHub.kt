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
        { event->event.identity?.let(PlaybackDisplaySnapshot::valid) ?: true },
        { it.kind.terminal },::timed)
    private fun port(id:String,accept:(PlaybackEvent)->Boolean={true},effect:(PlaybackEvent)->Unit)=
        PlaybackEventRouter.Port(id,accept,effect)
    private val ports=listOf(
        port("playback-invalidate") { e->
            PlaybackDisplaySnapshot.invalidate()
            if(e.kind!=PlaybackEventKind.PAUSE)EpisodeNavigator.invalidateControls()
        },
        port("quality-release",{it.kind==PlaybackEventKind.RELEASE}) { NativePlaybackQuality.onReleased(it.engine) },
        port("render-release",{it.kind==PlaybackEventKind.RELEASE}) { NativeVideoHostBridge.cancelVerification(it.engine) },
        port("media-session-capture") { MediaMetadataRepository.onPlaybackEvent(it) },
        port("episode-confirmation",{it.kind==PlaybackEventKind.PLAY}) { EpisodeNavigator.onNativePlayback(it.owner,it.engine,true) },
        port("continuity-observer") { InAppPlaybackContinuity.observeEngine(it.engine,it.action,it.owner) },
        port("mini-manager-observer") { NativeSeriesMiniBridge.onConfirmedEngine(it.engine,it.action) },
        port("mini-view-observer") { InAppMiniPlayer.onEngineCommand(it.engine,it.action,it.owner) },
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
    fun publish(event:PlaybackEvent) {
        LogUtil.info("播放事件 generation="+event.generation+
            " engine="+System.identityHashCode(event.engine)+" action="+event.action+" owner="+NativePlaybackSession.ownership())
        router.dispatch(event,ports)
    }
    fun resumed(a:Activity,preserveBackground:Boolean) {
        EpisodeNavigator.invalidateControls()
        PlaybackDisplaySnapshot.invalidate()
        FeatureFaultGuard.run("timeline-resume") { PlayerTimelineOverlay.resume(a) }
        FeatureFaultGuard.run("series-episode-label-resume") { SeriesEpisodeLabel.resume(a) }
        FeatureFaultGuard.run("lifecycle-process-resume") { PlaybackCoordinator.onActivityResumed(preserveBackground) }
        FeatureFaultGuard.run("lifecycle-media-resume") { SystemMediaBridge.onActivityResumed(a,preserveBackground) }
        if(!preserveBackground) {
            FeatureFaultGuard.run("lifecycle-continuity-resume") { InAppPlaybackContinuity.onResumed(a) }
            FeatureFaultGuard.run("lifecycle-manager-resume") { NativeSeriesMiniBridge.onResumed(a) }
            FeatureFaultGuard.run("audio-bar-resume") { InAppAudioBar.onResumed(a) }
        }
    }
    fun pausing(a:Activity?) {
        FeatureFaultGuard.run("timeline-pause") { PlayerTimelineOverlay.leave(a) }
        FeatureFaultGuard.run("series-episode-label-pause") { SeriesEpisodeLabel.leave(a) }
        FeatureFaultGuard.run("lifecycle-continuity-pause") { InAppPlaybackContinuity.beforeActivityPause(a) }
        FeatureFaultGuard.run("lifecycle-process-pause") { PlaybackCoordinator.onActivityPaused(a) }
        FeatureFaultGuard.run("lifecycle-media-pause") { SystemMediaBridge.onActivityPaused(a) }
        FeatureFaultGuard.run("lifecycle-background-pause") { BackgroundSeriesTransitionGuard.onActivityPaused(a) }
    }
    fun stopping(a:Activity?) {
        FeatureFaultGuard.run("lifecycle-media-stop") { SystemMediaBridge.onActivityStopped(a) }
        FeatureFaultGuard.run("audio-bar-stop") { InAppAudioBar.onStopped(a) }
    }
    fun stopped(a:Activity?) {
        FeatureFaultGuard.run("lifecycle-background-stop") { BackgroundSeriesTransitionGuard.onActivityStopped(a) }
    }
    fun userLeave(a:Activity?) {
        FeatureFaultGuard.run("audio-bar-leave") { InAppAudioBar.hideWindow() }
        FeatureFaultGuard.run("lifecycle-continuity-leave") { InAppPlaybackContinuity.onUserLeave(a) }
        FeatureFaultGuard.run("lifecycle-background-leave") { BackgroundSeriesTransitionGuard.onUserLeaveHint(a) }
        FeatureFaultGuard.run("lifecycle-media-leave") { SystemMediaBridge.onUserLeave(a) }
    }
    fun destroyed(a:Activity) {
        FeatureFaultGuard.run("episode-navigation-destroy") { EpisodeNavigator.onActivityDestroyed(a) }
        if(pendingUi?.owner?.get()===a) { RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_LABEL);pendingUi=null }
        FeatureFaultGuard.run("timeline-destroy") { PlayerTimelineOverlay.leave(a) }
        FeatureFaultGuard.run("series-episode-label-destroy") { SeriesEpisodeLabel.leave(a) }
        FeatureFaultGuard.run("lifecycle-manager-destroy") { NativeSeriesMiniBridge.onDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-continuity-destroy") { InAppPlaybackContinuity.onDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-overlay-destroy") { InAppMiniPlayer.onActivityClosed(a) }
        FeatureFaultGuard.run("lifecycle-media-destroy") { SystemMediaBridge.onActivityDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-background-destroy") { BackgroundSeriesTransitionGuard.onDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-session-destroy") { NativePlaybackSession.onDestroyed(a) }
    }
}
