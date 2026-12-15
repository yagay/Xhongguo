package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PlaybackStopPolicyTest {
    @Test fun catalogAnimationOnlyProtectsTheDialogPause() {
        val prefix="com.dragon.read.component.shortvideo.impl."
        fun frame(c:String,m:String)=StackTraceElement(c,m,null,1)
        val stack=arrayOf(frame(prefix+"v2.view.adapter.Example","pause"),
            frame(prefix+"catalogdialog.v2.ShortSeriesEpisodesDialogV2","expand"),
            frame("example.Listener","onAnimationEnd"))
        val pause=PlaybackStopPolicy.Operation.PAUSE
        assertTrue(PlaybackStopPolicy.catalogExpansion(pause,stack))
        assertFalse(PlaybackStopPolicy.catalogExpansion(pause,stack.take(2).toTypedArray()))
        assertFalse(PlaybackStopPolicy.catalogExpansion(pause,stack+frame("example.View","onClick")))
        assertFalse(PlaybackStopPolicy.catalogExpansion(pause,stack+frame("androidx.viewpager2.Callback","onPageSelected")))
        assertFalse(PlaybackStopPolicy.catalogExpansion(PlaybackStopPolicy.Operation.STOP,stack))
        assertFalse(PlaybackStopPolicy.catalogExpansion(PlaybackStopPolicy.Operation.RELEASE,stack))
    }
    private val base=PlaybackStopPolicy.Evidence(PlaybackStopPolicy.Operation.PAUSE,true,true,true)
    private fun protect(e:PlaybackStopPolicy.Evidence)=PlaybackStopPolicy.decide(e).protect
    @Test fun unknownPauseNeverCreatesNavigationLease() {
        assertFalse(protect(base))
        assertFalse(protect(base.copy(defaultPause=false)))
        assertFalse(protect(base.copy(lifecycle=true)))
        assertFalse(protect(base.copy(navigationLease=true)))
        assertTrue(protect(base.copy(lifecycle=true,navigationLease=true)))
        assertFalse(protect(base.copy(lifecycle=true,navigationLease=true,defaultPause=false)))
    }
    @Test fun mandatoryReasonsAlwaysAllow() {
        val lease=base.copy(lifecycle=true,navigationLease=true)
        assertTrue(protect(lease))
        assertFalse(protect(lease.copy(transport=true)))
        assertFalse(protect(lease.copy(audio=true)))
        assertFalse(protect(lease.copy(userGesture=true,lifecycle=false)))
        assertFalse(protect(lease.copy(cleanup=true)))
        assertFalse(protect(lease.copy(transition=true)))
        assertFalse(protect(lease.copy(verified=false)))
        assertFalse(protect(lease.copy(foreground=false)))
        assertFalse(protect(lease.copy(active=false)))
        assertFalse(protect(lease.copy(operation=PlaybackStopPolicy.Operation.RELEASE,defaultStop=true)))
    }
    @Test fun mandatoryReasonsHaveOneSharedPriority() {
        val evidence=base.copy(cleanup=true,transition=true,audio=true,userGesture=true,lifecycle=true,navigationLease=true)
        assertEquals(PlaybackStopPolicy.Reason.CLEANUP,PlaybackStopPolicy.decide(evidence).reason)
        assertEquals(PlaybackStopPolicy.Reason.TRANSITION,
            PlaybackStopPolicy.hardReason(evidence.operation,false,true,false,true,true,false))
        assertNull(PlaybackStopPolicy.hardReason(base.operation,false,false,false,false,true,true))
    }
    @Test fun stopProtectionIsOptIn() {
        val stop=base.copy(operation=PlaybackStopPolicy.Operation.STOP,lifecycle=true,navigationLease=true)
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
    @Test fun backScopeDoesNotLeakToAnotherOwnerOrGeneration() {
        val core=NavigationPlaybackCore<Any,Any>();val owner=Any();val engine=Any()
        val prior=core.enter(owner,engine,7,NavigationPlaybackCore.Phase.BACK)
        assertTrue(core.exiting(owner,engine,7))
        assertFalse(core.finishing(owner))
        assertFalse(core.exiting(owner,engine,8))
        assertFalse(core.exiting(Any(),engine,7))
        val nested=core.enter(owner,engine,7,NavigationPlaybackCore.Phase.FINISH)
        assertTrue(core.finishing(owner))
        core.leave(nested);assertFalse(core.finishing(owner))
        core.leave(prior);assertFalse(core.exiting(owner,engine,7))
    }
    @Test fun committedFinishIsRetiredByResumeOrReplacement() {
        val core=NavigationPlaybackCore<Any,Any>();val owner=Any();val engine=Any()
        core.commitFinish(owner,engine,7)
        assertTrue(core.exiting(owner,engine,7))
        core.sessionChanged(owner,engine,8)
        assertFalse(core.finishing(owner))
        core.commitFinish(owner,engine,8)
        core.resumed(Any());assertFalse(core.finishing(owner))
        core.commitFinish(owner,engine,8)
        core.destroyed(owner);assertFalse(core.finishing(owner))
    }
    @Test fun backStackEvidenceIsNotOrdinaryLifecycle() {
        fun frame(cls:String,method:String)=StackTraceElement(cls,method,"Test",1)
        assertTrue(SeriesExitPolicy.explicitStack(arrayOf(frame("androidx.activity.OnBackPressedDispatcher","onBackPressed"))))
        assertTrue(SeriesExitPolicy.explicitStack(arrayOf(frame("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity","finish"))))
        assertFalse(SeriesExitPolicy.explicitStack(arrayOf(frame("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity","onPause"))))
        assertFalse(SeriesExitPolicy.explicitStack(arrayOf(frame("com.other.Player","finish"))))
    }
    @Test fun navigationClicksAreNotManualPause() {
        assertTrue(protect(base.copy(userGesture=true,lifecycle=true,navigationLease=true)))
    }
    @Test fun innerPagerSelectionIsDifferentFromOuterDetailPager() {
        fun frame(cls:String,method:String)=StackTraceElement(cls,method,"Test",1)
        assertTrue(PlaybackStopPolicy.episodeSelection(arrayOf(frame("androidx.viewpager2.widget.c","onPageSelected"))))
        assertFalse(PlaybackStopPolicy.episodeSelection(arrayOf(frame("androidx.viewpager.widget.ViewPager","onPageScrollStateChanged"))))
    }
}
