package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PageMiniHostReturnTest {
    @Test fun oneExpansionSurvivesNativeRetriesAndCompletesOnlyOnce() {
        val expansion=PageMiniHostReturn.Expansion<Any>()
        val lease=Any()
        val original=requireNotNull(expansion.begin(lease))
        assertNull(expansion.begin(lease))
        assertTrue(expansion.finish(original))
        assertFalse(expansion.finish(original))
    }

    @Test fun cancelledExpansionCannotCompleteTheReplacement() {
        val expansion=PageMiniHostReturn.Expansion<Any>()
        val lease=Any()
        val cancelled=requireNotNull(expansion.begin(lease))
        expansion.cancel()
        val replacement=requireNotNull(expansion.begin(lease))
        assertFalse(expansion.finish(cancelled))
        assertTrue(expansion.finish(replacement))
    }

    @Test fun liveNativeHostCannotBeDetachedAfterThePageLosesOwnership() {
        val original=Any();val mini=Any()
        val action=PageMiniHostReturn.decide(mini,mini,original,owned=false,live=true,managerUsesMini=false)
        assertEquals(PageMiniHostReturn.Action.WAIT,action)
        assertFalse(action.canDetach)
    }

    @Test fun managerClaimOverridesThePagesDetachedState() {
        val original=Any();val mini=Any()
        val action=PageMiniHostReturn.decide(original,mini,original,owned=false,live=false,managerUsesMini=true)
        assertFalse(action.canDetach)
    }

    @Test fun restoreMustMoveTheRendererBeforeDetachment() {
        val original=Any();val mini=Any()
        val before=PageMiniHostReturn.decide(mini,mini,original,owned=true,live=true,managerUsesMini=false)
        val after=PageMiniHostReturn.decide(original,mini,original,owned=true,live=true,managerUsesMini=false)
        assertEquals(PageMiniHostReturn.Action.TRANSFER,before)
        assertFalse(before.canDetach)
        assertEquals(PageMiniHostReturn.Action.REPAIR,after)
        assertTrue(after.canDetach)
        assertTrue(PageMiniHostReturn.decide(mini,mini,original,owned=false,live=false,managerUsesMini=false).canDetach)
    }
}
