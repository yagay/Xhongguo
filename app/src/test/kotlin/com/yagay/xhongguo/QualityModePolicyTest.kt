package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class QualityModePolicyTest {
    @Test fun storedKeysRoundTripAllModes() {
        for(mode in 0..3) {
            val values=QualityModePolicy.values(mode)
            assertEquals(mode,QualityModePolicy.read(true,values.getValue("max_quality"),
                values.getValue("quality_smooth"),values.getValue("quality_balanced")))
            assertEquals(0,QualityModePolicy.read(false,values.getValue("max_quality"),
                values.getValue("quality_smooth"),values.getValue("quality_balanced")))
        }
    }
    @Test fun inconsistentLegacyFlagsAreDeterministic() {
        assertEquals(2,QualityModePolicy.read(true,true,true,true))
        assertEquals(0,QualityModePolicy.read(true,false,false,true))
        assertEquals(QualityModePolicy.values(0),QualityModePolicy.values(-1))
    }
}
