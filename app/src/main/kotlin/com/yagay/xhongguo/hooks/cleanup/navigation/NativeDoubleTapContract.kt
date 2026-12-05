package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Semantic owner shapes discovered from the current DEX. */
internal object NativeDoubleTapContract {
    data class Entry(val className: String, val ownerField: String = "", val ownerType: String = "",
        val parentType: String = "")
    const val GESTURE_LAYOUT="com.dragon.read.component.shortvideo.impl.shortserieslayer.speed.VideoGestureDetectLayout"
    private const val SIMPLE="android.view.GestureDetector\$SimpleOnGestureListener"
    private const val ADAPTER_PREFIX="com.dragon.read.component.shortvideo.impl.v2.view.adapter."
    private const val FULLSCREEN_PREFIX="com.dragon.read.component.shortvideo.impl.fullscreen."
    fun registrationMethods(loader:ClassLoader):List<Method> = runCatching {
        val layout=Class.forName(GESTURE_LAYOUT,false,loader)
        val setters=layout.declaredMethods.filter { !Modifier.isStatic(it.modifiers) &&
            !Modifier.isAbstract(it.modifiers) && it.returnType==Void.TYPE && it.parameterCount==1 &&
            it.parameterTypes[0].superclass?.name==SIMPLE }
        if(setters.map { it.parameterTypes[0] }.distinct().size==1)setters else emptyList()
    }.getOrDefault(emptyList())
    fun gestureBase(loader:ClassLoader):Class<*>?=
        registrationMethods(loader).map { it.parameterTypes[0] }.distinct().singleOrNull()
    fun runtimeCandidate(shape: DexSignatureIndex.Shape,base:String?):Boolean =
        shape.name==base || shape.parent==SIMPLE || (base!=null && shape.parent==base)
    private const val CENTER_CONFIG="com.dragon.read.component.shortvideo.api.config.ssconfig.CenterAnimationResConfigsWrap"
    private fun centerShape(shape:DexSignatureIndex.Shape)=shape.parent=="android.widget.FrameLayout" &&
        shape.fields.count { it==CENTER_CONFIG }==1 && shape.fields.any { it=="android.widget.ImageView" }
    fun matchesShape(shape:DexSignatureIndex.Shape,base:String?):Boolean {
        if(centerShape(shape))return true
        // The listener base itself is anchored by the unique public video layout setter.
        if(base!=null && shape.name==base && shape.parent==SIMPLE)return true
        if(shape.parent==SIMPLE && shape.fields==listOf(GESTURE_LAYOUT))return true
        if(base==null || shape.parent!=base || shape.fields.size!=1)return false
        val owner=shape.fields.single()
        return owner.startsWith(ADAPTER_PREFIX) || owner.startsWith(FULLSCREEN_PREFIX) && shape.name.startsWith(owner+"$")
    }
    fun resolveDiscovered(loader:ClassLoader,name:String):List<Method> = runCatching {
        val cls=Class.forName(name,false,loader)
        val fields=cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
        val shape=DexSignatureIndex.Shape(name,cls.superclass?.name.orEmpty(),fields.map { it.type.name })
        val base=gestureBase(loader)
        if(!matchesShape(shape,base?.name))return@runCatching emptyList<Method>()
        if(cls===base)return@runCatching resolveCallbacks(cls)
        if(centerShape(shape)) {
            if(ContractResolver.method(cls,"getPlayButtonView","android.view.View")==null ||
                ContractResolver.method(cls,"getPlayBtnAlpha","float")==null ||
                ContractResolver.method(cls,"setCanShowPlayBtn","void","boolean")==null ||
                ContractResolver.method(cls,"isAnimating","boolean")==null)return@runCatching emptyList<Method>()
            return@runCatching resolveCallbacks(cls)
        }
        val field=fields.single()
        if(cls.declaredConstructors.none { it.parameterTypes.toList()==listOf(field.type) })return@runCatching emptyList<Method>()
        resolveCallbacks(cls)
    }.getOrDefault(emptyList())
    private fun resolveCallbacks(cls:Class<*>):List<Method> = listOf("onDoubleTap","onDoubleTapEvent").mapNotNull { name->
        runCatching { cls.getDeclaredMethod(name,MotionEvent::class.java) }.getOrNull()?.takeIf {
            it.returnType==Boolean::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers) &&
                !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic
        }
    }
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
