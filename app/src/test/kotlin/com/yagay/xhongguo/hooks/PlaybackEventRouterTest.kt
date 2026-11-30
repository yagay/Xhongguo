package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlaybackEventRouterTest {
    @Test fun identityChangeStopsOldNonterminalEffects() {
        var current="a"
        val seen=mutableListOf<String>()
        val router=PlaybackEventRouter<String>({it==current},{false},{_,work->work()})
        router.dispatch("a",listOf(
            PlaybackEventRouter.Port("first") { seen.add(it);current="b" },
            PlaybackEventRouter.Port("second") { seen.add("stale") }
        ))
        assertEquals(listOf("a"),seen)
    }
    @Test fun terminalCleanupRunsEvenAfterReplacement() {
        val seen=mutableListOf<String>()
        val router=PlaybackEventRouter<String>({false},{it=="release"},{_,work->work()})
        val ports=listOf(PlaybackEventRouter.Port<String>("cleanup"){seen.add(it)})
        router.dispatch("play",ports)
        router.dispatch("release",ports)
        assertEquals(listOf("release"),seen)
    }
}
