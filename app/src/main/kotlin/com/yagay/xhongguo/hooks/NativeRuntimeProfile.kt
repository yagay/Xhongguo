package com.yagay.xhongguo.hooks

import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/** Known native renderer families, detected from live class contracts rather
 * than versionName. A family is a candidate only: each feature must still
 * validate all its own method/field types and live ownership before mutation.
 * Unknown or ambiguous wrapper types use the generic read-only SDK path. */
internal object NativeRuntimeProfile {
    enum class Family { REFERENCE, MODERN, UNKNOWN }
    private const val HANDLER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.PlayerHandlerExt"
    private val cache=WeakHashMap<ClassLoader,Family>()
    private val lastUnknown=WeakHashMap<ClassLoader,Long>()
    @Synchronized fun family(loader:ClassLoader):Family {
        cache[loader]?.let { return it }
        val now=android.os.SystemClock.uptimeMillis()
        if(lastUnknown[loader]?.let { now-it in 0L..1000L }==true)return Family.UNKNOWN
        fun load(n:String)=Class.forName(n,false,loader)
        val modern=runCatching {
            val d=NativeHostContractResolver.resolve(loader) ?: return@runCatching false
            val iface=load("sc5.f")
            val handler=load(HANDLER)
            d.wrapper.name=="sc5.y" && iface.isAssignableFrom(d.wrapper) &&
                handler.getDeclaredField("f").let { it.type==iface && !Modifier.isStatic(it.modifiers) } &&
                d.bind.name=="e" && d.wrapper.getDeclaredMethod("F").returnType==d.engine.type &&
                d.wrapper.getDeclaredMethod("z").returnType==FrameLayout::class.java
        }.getOrDefault(false)
        val reference=runCatching {
            val core=ReferenceHostContract.resolve(loader)
            val iface=ReferenceHostContract.resolve(loader,true)
            val handler=load(HANDLER)
            iface.wrapper.isAssignableFrom(core.wrapper) && core.holder==iface.holder &&
                core.bind.name=="z" && core.engine.name=="I" && core.host.name=="D" &&
                handler.getDeclaredField("f").let { it.type==iface.wrapper && !Modifier.isStatic(it.modifiers) } &&
                ReferenceHostContract.holderField(core).type==core.holder
        }.getOrDefault(false)
        val found=when {
            modern && !reference->Family.MODERN
            reference && !modern->Family.REFERENCE
            else->Family.UNKNOWN
        }
        // Cache positive structural evidence only. Allow late-loaded classes
        // to be retried; never permanently cache a transient missing class.
        if(found!=Family.UNKNOWN) { cache[loader]=found;lastUnknown.remove(loader) }
        else lastUnknown[loader]=now
        LogUtil.info("原生合同族识别 family=$found modern=$modern reference=$reference")
        return found
    }
    fun modern(loader:ClassLoader)=family(loader)==Family.MODERN
    fun reference(loader:ClassLoader)=family(loader)==Family.REFERENCE
}
