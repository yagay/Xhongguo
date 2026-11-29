package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.LogUtil

/** Ordered event fanout, not another playback state cache. */
internal object PlaybackEventHub {
    fun publish(engine:Any,action:String,activity:Activity?) {
        LogUtil.info("播放事件 generation="+NativePlaybackSession.generation()+
            " engine="+System.identityHashCode(engine)+" action=$action owner="+NativePlaybackSession.ownership())
        FeatureFaultGuard.run("media-session-capture") { MediaMetadataRepository.onPlaybackEvent(engine,action,activity) }
        FeatureFaultGuard.run("continuity-observer") { InAppPlaybackContinuity.observeEngine(engine,action,activity) }
        FeatureFaultGuard.run("mini-observer") {
            NativeSeriesMiniBridge.onConfirmedEngine(engine,action)
            InAppMiniPlayer.onEngineCommand(engine,action,activity)
        }
        FeatureFaultGuard.run("timeline-event") { PlayerTimelineOverlay.onPlaybackEvent(activity) }
        FeatureFaultGuard.run("series-episode-label-event") { SeriesEpisodeLabel.onPlaybackEvent(activity) }
        FeatureFaultGuard.run("audio-bar-event") { InAppAudioBar.onEngine(engine,action) }
        FeatureFaultGuard.run("media-observer") { SystemMediaBridge.onNativeEngineCommand(engine,action) }
        FeatureFaultGuard.run("audio-coordinator") {
            if(action=="play" || action=="start") AudioFocusCoordinator.onPlaying(engine,activity)
            else AudioFocusCoordinator.onEngineEnded(engine,action)
        }
    }
    fun resumed(a:Activity,preserveBackground:Boolean) {
        FeatureFaultGuard.run("timeline-resume") { PlayerTimelineOverlay.resume(a) }
        FeatureFaultGuard.run("series-episode-label-resume") { SeriesEpisodeLabel.resume(a) }
        PlaybackCoordinator.onActivityResumed(preserveBackground)
        SystemMediaBridge.onActivityResumed(a,preserveBackground)
        if(!preserveBackground) {
            InAppPlaybackContinuity.onResumed(a)
            NativeSeriesMiniBridge.onResumed(a)
            InAppAudioBar.onResumed(a)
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
        FeatureFaultGuard.run("timeline-destroy") { PlayerTimelineOverlay.leave(a) }
        FeatureFaultGuard.run("series-episode-label-destroy") { SeriesEpisodeLabel.leave(a) }
        FeatureFaultGuard.run("lifecycle-manager-destroy") { NativeSeriesMiniBridge.onDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-continuity-destroy") { InAppPlaybackContinuity.onDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-overlay-destroy") { InAppMiniPlayer.onActivityClosed(a) }
        FeatureFaultGuard.run("lifecycle-media-destroy") { SystemMediaBridge.onActivityDestroyed(a) }
        FeatureFaultGuard.run("lifecycle-session-destroy") { NativePlaybackSession.onDestroyed(a) }
    }
}
