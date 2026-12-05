package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class EpisodeNavigationTransactionTest {
    @Test fun oldNativeCompletionCannotRetireAReplacementWithTheSameTarget() {
        val transactions=EpisodeNavigationTransaction<EpisodeNavigationTransaction.Destination>()
        val first=EpisodeNavigationTransaction.Destination("series",1,"episode")
        val replacement=first.copy()

        assertTrue(transactions.begin(first))
        assertFalse(transactions.begin(replacement))
        assertTrue(transactions.finish(first))
        assertTrue(transactions.begin(replacement))
        assertFalse(transactions.finish(first))
        assertSame(replacement,transactions.current())
    }

    @Test fun successRequiresTheOriginalSeriesAndDestination() {
        val target=EpisodeNavigationTransaction.Destination("series",1,"episode")
        assertTrue(target.matches("series",1,"episode"))
        assertFalse(target.matches("another",1,"episode"))
        assertFalse(target.matches(null,1,"episode"))
        assertFalse(target.matches("series",2,"episode"))
        assertFalse(target.matches("series",1,"other"))
    }

    @Test fun nativeManagerMustAdvanceOnTheSamePlaybackRevision() {
        val progress=EpisodeNavigationTransaction.Progress()
        val wrapper=Any();val engine=Any()
        assertFalse(progress.observed(wrapper,engine,"episode",1,1000))
        assertFalse(progress.observed(wrapper,engine,"episode",1,1249))
        assertFalse(progress.observed(wrapper,engine,"episode",2,5000))
        assertTrue(progress.observed(wrapper,engine,"episode",2,5250))
        assertFalse(progress.observed(wrapper,Any(),"episode",2,5500))
    }
}
