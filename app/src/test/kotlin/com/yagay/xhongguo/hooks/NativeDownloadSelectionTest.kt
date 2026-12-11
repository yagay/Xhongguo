package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeDownloadSelectionTest {
    private enum class Q { SuperHigh, ExtremelyHigh, FourK, H_High, EightK, Auto }
    @Test fun chooseHighestOnlyFromNativeModel() {
        val candidates=listOf(Q.SuperHigh,Q.ExtremelyHigh,Q.FourK,Q.H_High,Q.EightK,Q.Auto)
        assertSame(Q.EightK,NativeDownloadSelection.highest(Q.SuperHigh,candidates) { it.name })
        assertSame(Q.FourK,NativeDownloadSelection.highest(Q.SuperHigh,candidates.take(3)) { it.name })
        assertSame(Q.SuperHigh,NativeDownloadSelection.highest(Q.SuperHigh,listOf(Q.SuperHigh,Q.H_High,Q.Auto)) { it.name })
    }
    @Test fun preserveOriginalWhenNotAnActualCandidateOrUnknown() {
        assertSame(Q.SuperHigh,NativeDownloadSelection.highest(Q.SuperHigh,listOf(Q.FourK)) { it.name })
        assertSame(Q.Auto,NativeDownloadSelection.highest(Q.Auto,listOf(Q.Auto,Q.FourK)) { it.name })
    }
}
