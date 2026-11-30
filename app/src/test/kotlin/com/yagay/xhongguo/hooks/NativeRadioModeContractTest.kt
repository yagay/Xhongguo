package com.yagay.xhongguo.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRadioModeContractTest {
    private val body=intArrayOf(0x2054,0x9d47,0x0038,7,0x0113,480,0x306e,0xbb01,0x0310,0x000e)

    @Test fun acceptsTheSdkRadioBridgeRegardlessOfDexIndices() {
        assertTrue(NativeRadioModeContract.exactBody(4,2,body))
        assertTrue(NativeRadioModeContract.exactBody(4,2,body.copyOf().apply { this[1]=211;this[7]=458 }))
    }

    @Test fun rejectsAnotherOptionOrAnArgumentThatIsNotTheIncomingFlag() {
        assertFalse(NativeRadioModeContract.exactBody(4,2,body.copyOf().apply { this[5]=481 }))
        assertFalse(NativeRadioModeContract.exactBody(4,2,body.copyOf().apply { this[8]=0x0210 }))
        assertFalse(NativeRadioModeContract.exactBody(4,2,body.copyOf().apply { this[3]=6 }))
    }
}
