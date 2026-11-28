package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ResolutionPolicyTest {
    @Test fun explicitRanksNotOrdinal() {
        assertTrue(ResolutionPolicy.rank("ExtremelyHigh") > ResolutionPolicy.rank("H_High"))
        assertTrue(ResolutionPolicy.rank("SuperHigh") > ResolutionPolicy.rank("H_High"))
        assertTrue(ResolutionPolicy.rank("FourK_60F") > ResolutionPolicy.rank("TwoK_HDR"))
        assertEquals(-1, ResolutionPolicy.rank("Auto"))
        assertEquals(-1, ResolutionPolicy.rank("HDR"))
        assertEquals(-1, ResolutionPolicy.rank("Undefine"))
    }
}
