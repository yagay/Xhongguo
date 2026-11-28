package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** CN 7.4.2.32 DEX audit. Obfuscated owners are gated by version AND structural signatures. */
internal object NativeDoubleTapContract {
    data class Entry(val className: String, val ownerField: String = "", val ownerType: String = "",
        val parentType: String = "")
    val latest = listOf(
        Entry("l55.h", "a", "com.dragon.read.component.shortvideo.impl.shortserieslayer.speed.VideoGestureDetectLayout",
            "android.view.GestureDetector\$SimpleOnGestureListener"),
        Entry("y65.o0", "a", "com.dragon.read.component.shortvideo.impl.v2.view.adapter.a", "l55.j"),
        Entry("com.dragon.read.component.shortvideo.impl.fullscreen.i\$d", "a",
            "com.dragon.read.component.shortvideo.impl.fullscreen.i", "l55.j"),
        Entry("yp4.e", "a", "hs4.b", "android.widget.FrameLayout")
    )
    fun resolve(loader: ClassLoader, entry: Entry): Method? = runCatching {
        val cls = Class.forName(entry.className, false, loader)
        if (entry.parentType.isNotEmpty() && cls.superclass?.name != entry.parentType) return@runCatching null
        if (entry.ownerField.isNotEmpty() &&
            cls.getDeclaredField(entry.ownerField).type.name != entry.ownerType) return@runCatching null
        cls.getDeclaredMethod("onDoubleTap", MotionEvent::class.java).takeIf {
            it.returnType == Boolean::class.javaPrimitiveType &&
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) &&
                !it.isBridge && !it.isSynthetic
        }
    }.getOrNull()
}
