package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.hooks.NativeTabSignals.Source
import org.junit.Assert.*
import org.junit.Test

class NativeTabSignalsTest {
    @Test fun oneTapCanReportTouchClickAndAcceptedNativeSelection() {
        val owner=Any()
        val signals=NativeTabSignals<Any>()
        assertTrue(signals.shouldDispatch(owner,"首页",10,Source.TOUCH))
        assertFalse(signals.shouldDispatch(owner,"首页",20,Source.CLICK))
        assertFalse(signals.shouldDispatch(owner,"首页",30,Source.NATIVE))
        assertTrue(signals.shouldDispatch(owner,"首页",80,Source.TOUCH))
        assertFalse(signals.shouldDispatch(owner,"首页",90,Source.CLICK))
    }

    @Test fun nativeSelectionsAreIndependentAcrossOwnersLabelsAndWindows() {
        data class Owner(val value:Int)
        val first=Owner(1)
        val second=Owner(1)
        val signals=NativeTabSignals<Owner>()
        assertTrue(signals.shouldDispatch(first,"首页",10,Source.CLICK))
        assertTrue(signals.shouldDispatch(second,"首页",11,Source.NATIVE))
        assertTrue(signals.shouldDispatch(second,"剧场",12,Source.NATIVE))
        assertTrue(signals.shouldDispatch(second,"剧场",400,Source.TOUCH))
        assertTrue(signals.shouldDispatch(second,"剧场",401,Source.TOUCH))
    }

    @Test fun tabCacheRequiresAllReflectedMembers() {
        val match=NativeTabSwitchContract.Match("callback","selected","lookup","native.Button")
        assertEquals(match,NativeTabSwitchContract.Match.decode(match.encode()))
        assertNull(NativeTabSwitchContract.Match.decode("callback|selected|lookup"))
        assertNull(NativeTabSwitchContract.Match.decode("callback| |lookup|native.Button"))
    }
}
