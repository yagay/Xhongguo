package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class DexGestureDiscoveryTest {
    @Test fun matchesTwoApkShapesWithoutObfuscatedNames() {
        val anchor=NativeDoubleTapContract.GESTURE_LAYOUT
        val parent="android.view.GestureDetector\$SimpleOnGestureListener"
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("yz4.h",parent,listOf(anchor)),"yz4.j"))
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("l55.h",parent,listOf(anchor)),"l55.j"))
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("yz4.j",parent,emptyList()),"yz4.j"))
        val adapter="com.dragon.read.component.shortvideo.impl.v2.view.adapter.a"
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("k15.m0","yz4.j",listOf(adapter)),"yz4.j"))
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("y65.o0","l55.j",listOf(adapter)),"l55.j"))
        val fullscreen="com.dragon.read.component.shortvideo.impl.fullscreen.i"
        assertTrue(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape(fullscreen+"\$d","l55.j",listOf(fullscreen)),"l55.j"))
        assertFalse(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("l55.h","java.lang.Object",listOf(anchor)),"l55.j"))
        assertFalse(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("float","android.view.GestureDetector\$SimpleOnGestureListener",listOf("com.dragon.read.component.shortvideo.impl.floatwindow.GestureLayout")),"l55.j"))
        assertFalse(NativeDoubleTapContract.matchesShape(DexSignatureIndex.Shape("wrong","l55.j",listOf(adapter,"java.lang.String")),"l55.j"))
    }
    @Test fun malformedDexRejected() {
        assertTrue(runCatching { DexSignatureIndex.search(ByteArray(112),"onDoubleTap","Z",listOf("Landroid/view/MotionEvent;")) }.isFailure)
    }
}
