package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class BackgroundPausePolicyTest {
    private val pause=PlaybackStopPolicy.Operation.PAUSE
    @Test fun firstLifecyclePauseDoesNotNeedConfirmedBackground() {
        assertTrue(BackgroundPausePolicy.permits(pause,true,true,true,false,false,false))
        assertTrue(BackgroundPausePolicy.inHandoff(1008,1000))
        // A 1.4s launcher animation exceeds the old single 500ms probe.
        assertTrue(BackgroundPausePolicy.inHandoff(2400,1000))
        assertFalse(BackgroundPausePolicy.inHandoff(4501,1000))
        assertFalse(BackgroundPausePolicy.inHandoff(999,1000))
    }
    @Test fun onlyCurrentPlayingSessionAndKnownLifecycleAreProtected() {
        assertFalse(BackgroundPausePolicy.permits(pause,false,true,true,false,false,false))
        assertFalse(BackgroundPausePolicy.permits(pause,true,false,true,false,false,false))
        assertFalse(BackgroundPausePolicy.permits(pause,true,true,false,false,true,false))
        assertFalse(BackgroundPausePolicy.permits(pause,true,true,true,false,false,true))
        assertFalse(BackgroundPausePolicy.permits(PlaybackStopPolicy.Operation.STOP,true,true,true,false,true,false))
        assertFalse(BackgroundPausePolicy.permits(PlaybackStopPolicy.Operation.RELEASE,true,true,true,false,true,false))
    }
    @Test fun delayedSdkCallbackRequiresPriorSameSessionLifecycle() {
        val frames=arrayOf(StackTraceElement("com.ss.ttvideoengine.ListenerCompact",
            "onPlaybackStateChanged","ListenerCompact.java",1))
        assertTrue(BackgroundPausePolicy.callback(frames))
        assertFalse(BackgroundPausePolicy.callback(arrayOf(StackTraceElement("example.Other",
            "onPlaybackStateChanged","Other.java",1))))
        assertFalse(BackgroundPausePolicy.permits(pause,true,true,false,true,false,false))
        assertTrue(BackgroundPausePolicy.permits(pause,true,true,false,true,true,false))
        assertFalse(BackgroundPausePolicy.permits(pause,false,true,false,true,true,false))
        assertFalse(BackgroundPausePolicy.permits(pause,true,true,false,true,true,true))
    }
}
