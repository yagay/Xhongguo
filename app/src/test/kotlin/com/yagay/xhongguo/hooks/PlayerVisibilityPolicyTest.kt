package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlayerVisibilityPolicyTest {
    private val base=PlayerVisibilityPolicy.Evidence(true,false,PlayerVisibilityPolicy.Page.SERIES,"page_series",null,1.0,true)
    @Test fun normalSeriesAlwaysWinsOverStaleMiniGeometry() {
        assertEquals(PlayerVisibilityPolicy.State.NORMAL,PlayerVisibilityPolicy.decide(base.copy(visibleFraction=0.0)))
    }
    @Test fun actualDetailIsHiddenEvenIfHostStillAttached() {
        assertEquals(PlayerVisibilityPolicy.State.HIDDEN,PlayerVisibilityPolicy.decide(base.copy(selectedSeries="page_series_detail")))
    }
    @Test fun ordinaryPauseIsNotPresentationEvidence() {
        assertEquals(PlayerVisibilityPolicy.State.NORMAL,PlayerVisibilityPolicy.decide(base.copy(page=PlayerVisibilityPolicy.Page.FEED,selectedSeries=null)))
        assertEquals(PlayerVisibilityPolicy.State.UNKNOWN,PlayerVisibilityPolicy.decide(base.copy(selectedSeries=null,visibleFraction=null,hostAttached=false)))
    }
    @Test fun feedNavigationAndReturn() {
        val feed=base.copy(page=PlayerVisibilityPolicy.Page.FEED,selectedSeries=null)
        assertEquals(PlayerVisibilityPolicy.State.HIDDEN,PlayerVisibilityPolicy.decide(feed.copy(feedSelected=false)))
        assertEquals(PlayerVisibilityPolicy.State.NORMAL,PlayerVisibilityPolicy.decide(feed.copy(feedSelected=true)))
    }
    @Test fun noMiniOverAnotherNativePlayer() {
        assertEquals(PlayerVisibilityPolicy.State.UNKNOWN,PlayerVisibilityPolicy.decide(base.copy(sameActivity=false,otherPlayer=true)))
        assertEquals(PlayerVisibilityPolicy.State.HIDDEN,PlayerVisibilityPolicy.decide(base.copy(sameActivity=false)))
    }
}
