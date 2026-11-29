package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LegacyUiRulesTest {
    @Test fun independentRulesPruneOnlyTheirOwnSubtrees() {
        val seen=linkedMapOf<String,Int>()
        val all=LegacyUiRules.QUICK or LegacyUiRules.PROGRESS
        LegacyUiRules.walk("root",all,{ if(it=="root")listOf("child") else emptyList() }) { node,mask->
            seen[node]=mask
            if(node=="root")LegacyUiRules.QUICK else LegacyUiRules.PROGRESS
        }
        assertEquals(all,seen["root"])
        assertEquals(LegacyUiRules.PROGRESS,seen["child"])
        assertEquals(2,seen.size)
    }
    @Test fun fullyMatchedParentDoesNotVisitChildren() {
        var count=0
        LegacyUiRules.walk("root",LegacyUiRules.REFRESH,{ listOf("child") }) { _,mask->count++;mask }
        assertEquals(1,count)
    }
}
