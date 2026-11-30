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
    fun publish(event:PlaybackEvent) {
        val engine=event.engine
        val action=event.action
        val activity=event.owner
        val generation=event.generation
        val kind=event.kind
        // Release events deliberately carry the retiring engine even after the
        // current session is cleared. Never reject cleanup by current VID.
        if(kind==PlaybackEventKind.PLAY && event.identity!=null && !PlaybackDisplaySnapshot.valid(event.identity))return
        PlaybackDisplaySnapshot.invalidate()
        if(kind!=PlaybackEventKind.PAUSE)EpisodeNavigator.invalidateControls()
        if(kind==PlaybackEventKind.RELEASE) {
            NativePlaybackQuality.onReleased(engine)
            NativeVideoHostBridge.cancelVerification(engine)
        }
        LogUtil.info("播放事件 generation="+NativePlaybackSession.generation()+
            " engine="+System.identityHashCode(engine)+" action=$action owner="+NativePlaybackSession.ownership())
        timed("media-session-capture") { MediaMetadataRepository.onPlaybackEvent(event) }
        if(kind==PlaybackEventKind.PLAY)timed("episode-confirmation") {
            EpisodeNavigator.onNativePlayback(activity,engine,true)
        }
        timed("continuity-observer") { InAppPlaybackContinuity.observeEngine(engine,action,activity) }
        timed("mini-manager-observer") { NativeSeriesMiniBridge.onConfirmedEngine(engine,action) }
        timed("mini-view-observer") { InAppMiniPlayer.onEngineCommand(engine,action,activity) }
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())queueUi(activity,generation)
        else main.post { queueUi(activity,generation) }
        timed("audio-bar-event") { InAppAudioBar.onEngine(engine,action) }
        timed("media-observer") { SystemMediaBridge.onNativeEngineCommand(engine,action) }
        timed("audio-coordinator") {
            if(kind==PlaybackEventKind.PLAY)AudioFocusCoordinator.onPlaying(engine,activity)
            else AudioFocusCoordinator.onEngineEnded(engine,action)
        }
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
