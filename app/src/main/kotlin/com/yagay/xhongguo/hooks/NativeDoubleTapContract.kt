package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** CN 7.4.2.32 DEX audit. Obfuscated owners are gated by version AND structural signatures. */
internal object NativeDoubleTapContract {
    data class Entry(val className: String, val ownerField: String = "", val ownerType: String = "",
        val parentType: String = "")
    const val GESTURE_LAYOUT="com.dragon.read.component.shortvideo.impl.shortserieslayer.speed.VideoGestureDetectLayout"
    private const val SIMPLE="android.view.GestureDetector\$SimpleOnGestureListener"
    private const val ADAPTER_PREFIX="com.dragon.read.component.shortvideo.impl.v2.view.adapter."
    private const val FULLSCREEN_PREFIX="com.dragon.read.component.shortvideo.impl.fullscreen."
    val older = listOf(
        Entry("yz4.h","a",GESTURE_LAYOUT,SIMPLE),
        Entry("k15.m0","a",ADAPTER_PREFIX+"a","yz4.j"),
        Entry(FULLSCREEN_PREFIX+"f\$d","a",FULLSCREEN_PREFIX+"f","yz4.j"),
        Entry("il4.e","a","on4.b","android.widget.FrameLayout")
    )
    fun gestureBase(loader:ClassLoader):Class<*>?=runCatching {
        val layout=Class.forName(GESTURE_LAYOUT,false,loader)
        layout.declaredMethods.filter { it.returnType==Void.TYPE && it.parameterCount==1 &&
            it.parameterTypes[0].superclass?.name==SIMPLE }
            .map { it.parameterTypes[0] }.distinct().singleOrNull()
    }.getOrNull()
    private const val CENTER_CONFIG="com.dragon.read.component.shortvideo.api.config.ssconfig.CenterAnimationResConfigsWrap"
    private fun centerShape(shape:DexSignatureIndex.Shape)=shape.parent=="android.widget.FrameLayout" &&
        shape.fields.count { it==CENTER_CONFIG }==1 && shape.fields.any { it=="android.widget.ImageView" }
    fun matchesShape(shape:DexSignatureIndex.Shape,base:String?):Boolean {
        if(centerShape(shape))return true
        if(shape.parent==SIMPLE && shape.fields==listOf(GESTURE_LAYOUT))return true
        if(base==null || shape.parent!=base || shape.fields.size!=1)return false
        val owner=shape.fields.single()
        return owner.startsWith(ADAPTER_PREFIX) || owner.startsWith(FULLSCREEN_PREFIX) && shape.name.startsWith(owner+"$")
    }
    fun resolveDiscovered(loader:ClassLoader,name:String):Method?=runCatching {
        val cls=Class.forName(name,false,loader)
        val fields=cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
        val shape=DexSignatureIndex.Shape(name,cls.superclass?.name.orEmpty(),fields.map { it.type.name })
        if(!matchesShape(shape,gestureBase(loader)?.name))return@runCatching null
        if(centerShape(shape)) {
            if(ContractResolver.method(cls,"getPlayButtonView","android.view.View")==null ||
                ContractResolver.method(cls,"getPlayBtnAlpha","float")==null ||
                ContractResolver.method(cls,"setCanShowPlayBtn","void","boolean")==null ||
                ContractResolver.method(cls,"isAnimating","boolean")==null)return@runCatching null
            return@runCatching resolve(loader,Entry(name,parentType=shape.parent))
        }
        val field=fields.single()
        if(cls.declaredConstructors.none { it.parameterTypes.toList()==listOf(field.type) })return@runCatching null
        resolve(loader,Entry(name,field.name,field.type.name,shape.parent))
    }.getOrNull()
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
