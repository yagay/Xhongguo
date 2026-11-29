package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class RuntimeSettingsValuesTest {
    @Test fun allReadersSeeTheCapturedRevision() {
        val map=mutableMapOf<String,Any>("master_on" to true,"mini_window_ratio" to 2)
        val values=RuntimeSettingsValues(map)
        map["master_on"]=false
        map["mini_window_ratio"]=0
        assertTrue(values.getBoolean("master_on",false))
        assertEquals(2,values.getInt("mini_window_ratio",0))
        assertEquals(1f,values.getFloat("unknown",1f),0f)
    }
}
