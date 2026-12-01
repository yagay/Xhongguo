package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DynamicPlayerControlContractTest {
    private class BrightnessAction

    @Test fun oledFilterLeavesOtherActionsInTheirOriginalOrder() {
        val before=Any()
        val after=Any()
        val original=listOf(before,BrightnessAction(),null,after,BrightnessAction())
        assertEquals(listOf(before,null,after),NativeOledActions.withoutBrightness(original,BrightnessAction::class.java))
        assertEquals(5,original.size)
        assertNull(NativeOledActions.withoutBrightness(listOf(before,after),BrightnessAction::class.java))
    }

    @Test fun cachedMatchRequiresTheVerifiedMembers() {
        val oled=NativeOledActions.Match("native.Action","description","value","native.Dispatch","apply")
        assertEquals(oled,NativeOledActions.Match.decode(oled.encode()))
        assertNull(NativeOledActions.Match.decode("native.Action|description|value|native.Dispatch"))
        val timeline=NativeTimelineContract.Match("native.SeekBar","track")
        assertEquals(timeline,NativeTimelineContract.Match.decode(timeline.encode()))
        assertNull(NativeTimelineContract.Match.decode("native.SeekBar|"))
    }
}
