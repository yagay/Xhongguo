package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test
import android.view.View

class VisibilityConstraintsTest {
    @Test fun strongestOwnerWins() {
        assertEquals(View.GONE,VisibilityConstraints.resolve(View.VISIBLE,listOf(View.INVISIBLE,View.GONE)))
        assertEquals(View.INVISIBLE,VisibilityConstraints.resolve(View.VISIBLE,listOf(View.INVISIBLE)))
        assertEquals(View.VISIBLE,VisibilityConstraints.resolve(View.VISIBLE,emptyList()))
    }
    @Test fun nativeNonVisibleStateIsNotOverwritten() {
        assertEquals(View.INVISIBLE,VisibilityConstraints.resolve(View.INVISIBLE,listOf(View.GONE)))
        assertEquals(View.GONE,VisibilityConstraints.resolve(View.GONE,listOf(View.INVISIBLE)))
    }
}
