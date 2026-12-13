package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PlaybackStopPolicyTest {
    private val base=PlaybackStopPolicy.Evidence(PlaybackStopPolicy.Operation.PAUSE,true,true,true)
    private fun protect(e:PlaybackStopPolicy.Evidence)=PlaybackStopPolicy.decide(e).protect
    @Test fun unknownPauseProtectedByDefault() {
        assertTrue(protect(base))
        assertFalse(protect(base.copy(defaultPause=false)))
        assertTrue(protect(base.copy(defaultPause=false,lifecycle=true)))
    }
    @Test fun mandatoryReasonsAlwaysAllow() {
        assertFalse(protect(base.copy(transport=true)))
        assertFalse(protect(base.copy(audio=true)))
        assertFalse(protect(base.copy(userGesture=true)))
        assertFalse(protect(base.copy(cleanup=true)))
        assertFalse(protect(base.copy(transition=true)))
        assertFalse(protect(base.copy(verified=false)))
        assertFalse(protect(base.copy(foreground=false)))
        assertFalse(protect(base.copy(active=false)))
        assertFalse(protect(base.copy(operation=PlaybackStopPolicy.Operation.RELEASE,defaultStop=true)))
    }
    @Test fun mandatoryReasonsHaveOneSharedPriority() {
        val evidence=base.copy(cleanup=true,transition=true,audio=true,userGesture=true)
        assertEquals(PlaybackStopPolicy.Reason.CLEANUP,PlaybackStopPolicy.decide(evidence).reason)
        assertEquals(PlaybackStopPolicy.Reason.TRANSITION,
            PlaybackStopPolicy.hardReason(evidence.operation,false,true,false,true,true,false))
        assertNull(PlaybackStopPolicy.hardReason(base.operation,false,false,false,false,true,true))
    }
    @Test fun stopProtectionIsOptIn() {
        val stop=base.copy(operation=PlaybackStopPolicy.Operation.STOP)
        assertFalse(protect(stop))
        assertTrue(protect(stop.copy(defaultStop=true)))
        assertFalse(protect(stop.copy(defaultStop=true,transition=true)))
        assertFalse(protect(stop.copy(defaultStop=true,cleanup=true)))
    }
    @Test fun explicitSeriesExitNeverRetainsTheDepartingPlayer() {
        assertTrue(SeriesExitPolicy.allows(true,true,false,true,false))
        assertTrue(SeriesExitPolicy.allows(true,true,true,false,false))
        assertTrue(SeriesExitPolicy.allows(true,true,false,false,true))
        assertFalse(SeriesExitPolicy.allows(true,true,false,false,false))
        assertFalse(SeriesExitPolicy.allows(false,true,true,true,true))
        assertFalse(SeriesExitPolicy.allows(true,false,true,true,true))
    }
    @Test fun backStackEvidenceIsNotOrdinaryLifecycle() {
        fun frame(cls:String,method:String)=StackTraceElement(cls,method,"Test",1)
        assertTrue(SeriesExitPolicy.explicitStack(arrayOf(frame("androidx.activity.OnBackPressedDispatcher","onBackPressed"))))
        assertTrue(SeriesExitPolicy.explicitStack(arrayOf(frame("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity","finish"))))
        assertFalse(SeriesExitPolicy.explicitStack(arrayOf(frame("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity","onPause"))))
        assertFalse(SeriesExitPolicy.explicitStack(arrayOf(frame("com.other.Player","finish"))))
    }
    @Test fun navigationClicksAreNotManualPause() {
        assertTrue(protect(base.copy(userGesture=true,lifecycle=true)))
    }
    @Test fun innerPagerSelectionIsDifferentFromOuterDetailPager() {
        fun frame(cls:String,method:String)=StackTraceElement(cls,method,"Test",1)
        assertTrue(PlaybackStopPolicy.episodeSelection(arrayOf(frame("androidx.viewpager2.widget.c","onPageSelected"))))
        assertFalse(PlaybackStopPolicy.episodeSelection(arrayOf(frame("androidx.viewpager.widget.ViewPager","onPageScrollStateChanged"))))
    }
}
