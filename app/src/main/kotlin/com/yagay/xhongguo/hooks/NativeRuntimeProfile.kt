package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/** Exact compatibility check for the reference APK. */
internal object NativeRuntimeProfile {
    private const val HANDLER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.PlayerHandlerExt"
    private val verified=WeakHashMap<ClassLoader,Boolean>()
    private val lastMiss=WeakHashMap<ClassLoader,Long>()
    @Synchronized fun reference(loader:ClassLoader):Boolean {
        verified[loader]?.let { return it }
        val now=android.os.SystemClock.uptimeMillis()
        if(lastMiss[loader]?.let { now-it in 0L..1000L }==true)return false
        val discovered=NativeHostContractResolver.resolve(loader)
        if(discovered!=null && discovered.wrapper.name!=NativeFamilyContract.reference.host.wrapper) {
            verified[loader]=false
            lastMiss.remove(loader)
            return false
        }
        val reference=runCatching {
            val core=ReferenceHostContract.resolve(loader)
            val iface=ReferenceHostContract.resolve(loader,true)
            val handler=Class.forName(HANDLER,false,loader)
            iface.wrapper.isAssignableFrom(core.wrapper) && core.holder==iface.holder &&
                core.bind.name==NativeFamilyContract.reference.host.bind && core.engine.name=="I" && core.host.name=="D" &&
                handler.getDeclaredField("f").let { it.type==iface.wrapper && !Modifier.isStatic(it.modifiers) } &&
                ReferenceHostContract.holderField(core).type==core.holder
        }.getOrDefault(false)
        if(reference) {
            verified[loader]=true
            lastMiss.remove(loader)
            LogUtil.info("原生参考合同已验证")
        } else lastMiss[loader]=now
        return reference
    }
}
