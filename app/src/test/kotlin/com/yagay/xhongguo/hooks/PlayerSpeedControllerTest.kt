package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PlayerSpeedControllerTest {
    @Test fun speedOptionsAndInvalidInput() {
        assertEquals(1f,PlayerSpeedController.normalize(Float.NaN),0f)
        assertEquals(1.26f,PlayerSpeedController.normalize(1.26f),0f)
        assertEquals(425,PlayerSpeedController.percent(4.25f))
        assertEquals(1000,PlayerSpeedController.percent(10f))
        assertEquals(175,PlayerSpeedController.percent(1.75f))
    }
    @Test fun boundedIndexedScanSignalsIncompleteWork() {
        val seen=mutableListOf<Int>()
        val complete=LegacyUiRules.walkIndexed(0,LegacyUiRules.QUICK,{ if(it<4)1 else 0 },{ n,_->n+1 },2) { node,_->seen.add(node);0 }
        assertFalse(complete)
        assertEquals(listOf(0,1),seen)
    }
}
