package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeMenuFilterModeTest {
    @Test fun legacyModeKeepsUnknownAndUnselected() {
        val source=listOf("SPEED","SHARE","NEW")
        val result=NativeMenuFilter.filterByMode(source,{it},setOf("SHARE"),NativeMenuFilter.Mode.HIDE_SELECTED)
        assertEquals(listOf("SPEED","NEW"),result.items)
    }

    @Test fun allowlistModeHidesNewItems() {
        val source=listOf("SPEED","SHARE","NEW")
        val result=NativeMenuFilter.filterByMode(source,{it},setOf("SPEED"),NativeMenuFilter.Mode.SHOW_SELECTED)
        assertEquals(listOf("SPEED"),result.items)
    }

    @Test fun allowlistModeHidesUnidentifiedItems() {
        val result=NativeMenuFilter.filterByMode(listOf("SPEED","unknown"),{it.takeIf { v->v=="SPEED" }},setOf("SPEED"),NativeMenuFilter.Mode.SHOW_SELECTED)
        assertEquals(listOf("SPEED"),result.items)
    }
}
