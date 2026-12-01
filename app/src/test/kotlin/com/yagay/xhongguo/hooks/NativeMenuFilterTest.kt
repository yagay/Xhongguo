package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeMenuFilterTest {
    @Test fun noChangeReturnsTheOriginalNativeList() {
        val source=listOf("a",null,"b")
        val result=NativeMenuFilter.filter(source,{it},{false})
        assertSame(source,result.items)
        assertTrue(result.removed.isEmpty())
    }
    @Test fun preservesUnknownItemsAndOrder() {
        val source=listOf("a","hide",null,"b","hide","c")
        val observed=mutableListOf<String>()
        val result=NativeMenuFilter.filter(source,{it},{it=="hide"}) { _,id->observed.add(id) }
        assertEquals(listOf("a",null,"b","c"),result.items)
        assertEquals(listOf("hide","hide"),result.removed)
        assertEquals(listOf("a","hide","b","hide","c"),observed)
        assertEquals(6,source.size)
    }
}
