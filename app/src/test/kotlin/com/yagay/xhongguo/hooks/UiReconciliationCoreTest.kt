package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class UiReconciliationCoreTest {
    @Test fun pauseReleasesPlayerRulesButNotRefresh() {
        val all=LegacyUiRules.QUICK or LegacyUiRules.TOOLBAR or LegacyUiRules.PROGRESS or LegacyUiRules.REFRESH
        assertEquals(all,UiRuleActivation.mask(true,false,true,true,true,true,true))
        assertEquals(LegacyUiRules.REFRESH,UiRuleActivation.mask(true,true,true,true,true,true,true))
        assertEquals(all,UiRuleActivation.mask(true,true,false,true,true,true,true,true))
        assertEquals(0,UiRuleActivation.mask(false,false,false,true,true,true,true))
    }
    @Test fun stageFailureDoesNotStarveOtherFeatures() {
        val owner=Any();val called=mutableListOf<String>();val failures=mutableListOf<String>()
        val c=UiReconciliationCore<Any>({owner},{true}) { id,work->
            try { work() } catch(e:Exception) { failures.add(id) }
        }
        c.run(owner,listOf(UiReconciliationCore.Port("first") { error("test") },
            UiReconciliationCore.Port("second") { called.add("second") }))
        assertEquals(listOf("first"),failures);assertEquals(listOf("second"),called)
    }
    @Test fun aReplacementActivityStopsTheOldPass() {
        val owner=Any();var active=owner;var later=false
        val c=UiReconciliationCore<Any>({active},{true}) { _,work->work() }
        c.run(owner,listOf(UiReconciliationCore.Port("change") { active=Any() },
            UiReconciliationCore.Port("late") { later=true }))
        assertFalse(later)
    }
}
