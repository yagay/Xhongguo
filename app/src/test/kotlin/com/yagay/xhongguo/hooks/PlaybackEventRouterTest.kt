package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlaybackEventRouterTest {
    @Test fun failedFilterDoesNotPreventLaterPorts() {
        val seen=mutableListOf<String>()
        val router=PlaybackEventRouter<String>({true},{false}) { route,work ->
            try { work() } catch (_:IllegalStateException) { seen.add(route) }
        }
        router.dispatch("play",listOf(
            PlaybackEventRouter.Port("failed",{error("filter failure")}) { seen.add("unexpected") },
            PlaybackEventRouter.Port("next") { seen.add(it) }
        ))
        assertEquals(listOf("failed","play"),seen)
    }

    @Test fun identityChangeInFilterSkipsTheOldEffect() {
        var current=true
        val router=PlaybackEventRouter<String>({current},{false},{_,work->work()})
        router.dispatch("play",listOf(
            PlaybackEventRouter.Port("replace",{current=false;true}) { fail("stale effect") }
        ))
        assertFalse(current)
    }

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
    @Test fun sameEngineReactivationStopsRemainingTerminalCleanup() {
        val seen=mutableListOf<String>()
        var terminalCurrent=true
        val router=PlaybackEventRouter<String>({false},{true},{_,work->work()})
        router.dispatch("stop",listOf(
            PlaybackEventRouter.Port("first") { seen.add(it);terminalCurrent=false },
            PlaybackEventRouter.Port("late") { fail("stale cleanup") }
        ),{terminalCurrent})
        assertEquals(listOf("stop"),seen)
    }
    @Test fun terminalFilterCannotRetireAReactivatedEngine() {
        var terminalCurrent=true
        val router=PlaybackEventRouter<String>({false},{true},{_,work->work()})
        router.dispatch("release",listOf(
            PlaybackEventRouter.Port("retire",{terminalCurrent=false;true}) { fail("stale cleanup") }
        ),{terminalCurrent})
        assertFalse(terminalCurrent)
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
