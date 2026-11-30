package com.yagay.xhongguo.hooks

import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/** Exact compatibility profiles for audited native mutation transactions.
 * General wrapper/engine/host discovery belongs to NativeHostContractResolver
 * and does not depend on these names. Do not classify a renamed wrapper as a
 * known transfer family merely because its read-only contract is compatible. */
internal object NativeRuntimeProfile {
    enum class Family { REFERENCE, MODERN, UNKNOWN }
    private const val HANDLER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.PlayerHandlerExt"
    private val key=NativeContractRegistry.Key("native-family",Family::class.java)
    private val lastUnknown=WeakHashMap<ClassLoader,Long>()
    @Synchronized fun family(loader:ClassLoader):Family {
        NativeContractRegistry.get(loader,key)?.let { return it }
        val now=android.os.SystemClock.uptimeMillis()
        if(lastUnknown[loader]?.let { now-it in 0L..1000L }==true)return Family.UNKNOWN
        fun load(n:String)=Class.forName(n,false,loader)
        val modern=runCatching {
            val d=NativeHostContractResolver.resolve(loader) ?: return@runCatching false
            val iface=load(NativeFamilyContract.modern.host.iface)
            val handler=load(HANDLER)
            d.wrapper.name==NativeFamilyContract.modern.host.wrapper && iface.isAssignableFrom(d.wrapper) &&
                handler.getDeclaredField("f").let { it.type==iface && !Modifier.isStatic(it.modifiers) } &&
                d.wrapperInterface==iface && d.bind.name==NativeFamilyContract.modern.host.bind &&
                d.host.type==FrameLayout::class.java
        }.getOrDefault(false)
        val reference=runCatching {
            val core=ReferenceHostContract.resolve(loader)
            val iface=ReferenceHostContract.resolve(loader,true)
            val handler=load(HANDLER)
            iface.wrapper.isAssignableFrom(core.wrapper) && core.holder==iface.holder &&
                core.bind.name==NativeFamilyContract.reference.host.bind && core.engine.name=="I" && core.host.name=="D" &&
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
        if(found!=Family.UNKNOWN) { NativeContractRegistry.put(loader,key,found);lastUnknown.remove(loader) }
        else lastUnknown[loader]=now
        LogUtil.info("原生合同族识别 family=$found modern=$modern reference=$reference")
        return found
    }
    fun modern(loader:ClassLoader)=family(loader)==Family.MODERN
    fun reference(loader:ClassLoader)=family(loader)==Family.REFERENCE
}
