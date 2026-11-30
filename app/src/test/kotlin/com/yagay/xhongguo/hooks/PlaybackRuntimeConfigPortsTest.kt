package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class PlaybackRuntimeConfigPortsTest {
    private val off=PlaybackRuntimeConfig(true,PlaybackRuntimeConfig.Mode.OFF,false)
    @Test fun switchingToMiniReconcilesOnlyRelevantPorts() {
        val next=off.copy(mode=PlaybackRuntimeConfig.Mode.MINI)
        assertEquals(setOf(PlaybackRuntimeConfig.Port.STOP_POLICY,PlaybackRuntimeConfig.Port.AUDIO_BAR,
            PlaybackRuntimeConfig.Port.CONTINUITY,PlaybackRuntimeConfig.Port.PAGE_DISPLAY,
            PlaybackRuntimeConfig.Port.MANAGER_DISPLAY),PlaybackRuntimeConfig.changes(off,next))
    }
    @Test fun mediaAndRatioAreIndependentAndFullReconcilesEverything() {
        assertEquals(setOf(PlaybackRuntimeConfig.Port.MEDIA),PlaybackRuntimeConfig.changes(off,off.copy(systemMedia=true)))
        assertEquals(setOf(PlaybackRuntimeConfig.Port.RATIO),PlaybackRuntimeConfig.changes(off,off.copy(miniRatio=1)))
        assertEquals(PlaybackRuntimeConfig.Port.entries.toSet(),PlaybackRuntimeConfig.changes(off,off,true))
    }
}
