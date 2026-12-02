package com.yagay.xhongguo.ui

import org.junit.Assert.*
import org.junit.Test

class SettingsSwitchGeometryTest {
    @Test fun thumbStaysCircularAndInsetEvenWithDistortedFrameworkBounds() {
        assertEquals(9f,SettingsSwitchGeometry.thumbRadius(24f,24f,24f),.001f)
        assertEquals(6f,SettingsSwitchGeometry.thumbRadius(16f,22f,24f),.001f)
        assertEquals(9f,SettingsSwitchGeometry.thumbRadius(24f,40f,24f),.001f)
        assertEquals(9f,SettingsSwitchGeometry.thumbRadius(48f,24f,24f),.001f)
        assertEquals(0f,SettingsSwitchGeometry.thumbRadius(0f,24f,24f),.001f)
    }
}
