package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class LandscapeTapPolicyTest {
    @Test fun landscapeSwipeUsesSelectedWrapperEvenWhenOldSessionSurvives() {
        assertTrue(LandscapeTargetPolicy.accepts(1,true,"next","next"))
        assertTrue(LandscapeTargetPolicy.accepts(2,true,"next","next"))
        assertFalse(LandscapeTargetPolicy.accepts(1,true,"next","previous"))
        assertFalse(LandscapeTargetPolicy.accepts(1,true,"next",null))
        assertFalse(LandscapeTargetPolicy.accepts(1,false,"next","next"))
        assertFalse(LandscapeTargetPolicy.accepts(0,true,"next","next"))
    }

    @Test fun secondTapIsConsumedOnlyForSameVerifiedTarget() {
        val gate=LandscapeTapPolicy()
        assertFalse(gate.down(0,500f,500f,1,30f,40,300))
        gate.up(45,500f,500f,12f,100)
        assertFalse(gate.down(110,502f,502f,2,30f,40,300))
        gate.up(145,502f,502f,12f,100)
        assertTrue(gate.down(205,504f,504f,2,30f,40,300))
    }
    @Test fun dragAndLongPressNeverArmNextTap() {
        val gate=LandscapeTapPolicy()
        assertFalse(gate.down(0,500f,500f,1,30f,40,300))
        gate.move(550f,500f,12f)
        gate.up(70,500f,500f,12f,100)
        assertFalse(gate.down(130,500f,500f,1,30f,40,300))
        gate.up(330,500f,500f,12f,100)
        assertFalse(gate.down(390,500f,500f,1,30f,40,300))
    }
    @Test fun missingTargetClearsPreviousTap() {
        val gate=LandscapeTapPolicy()
        gate.down(0,500f,500f,1,30f,40,300)
        gate.up(60,500f,500f,12f,100)
        assertFalse(gate.down(110,500f,500f,0,30f,40,300))
        gate.up(160,500f,500f,12f,100)
        assertFalse(gate.down(220,500f,500f,1,30f,40,300))
    }
}
