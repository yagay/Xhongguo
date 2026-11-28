package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.LogUtil

/** Ordered event fanout, not another playback state cache. */
internal object PlaybackEventHub {
    fun publish(engine:Any,action:String,activity:Activity?) {
        LogUtil.info("播放事件 generation="+NativePlaybackSession.generation()+
            " engine="+System.identityHashCode(engine)+" action=$action owner="+NativePlaybackSession.ownership())
        FeatureFaultGuard.run("continuity-observer") { InAppPlaybackContinuity.observeEngine(engine,action,activity) }
        FeatureFaultGuard.run("mini-observer") {
            NativeSeriesMiniBridge.onConfirmedEngine(engine,action)
            InAppMiniPlayer.onEngineCommand(engine,action,activity)
        }
        FeatureFaultGuard.run("media-observer") { SystemMediaBridge.onNativeEngineCommand(engine,action) }
        FeatureFaultGuard.run("audio-coordinator") {
            if(action=="play" || action=="start") AudioFocusCoordinator.onPlaying(engine,activity)
            else AudioFocusCoordinator.onEngineEnded(engine,action)
        }
    }
    fun resumed(a:Activity,preserveBackground:Boolean) {
        PlaybackCoordinator.onActivityResumed(preserveBackground)
        SystemMediaBridge.onActivityResumed(a,preserveBackground)
        if(!preserveBackground) {
            InAppPlaybackContinuity.onResumed(a)
            NativeSeriesMiniBridge.onResumed(a)
        }
    }
}
