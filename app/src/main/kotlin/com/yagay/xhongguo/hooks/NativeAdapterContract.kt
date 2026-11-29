package com.yagay.xhongguo.hooks

import android.content.Context
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Shared exact adapter/handler access. The handler has two same-typed
 * wrapper fields in both APKs; keep the audited active field, never choose
 * by declaration order or invoke the lazy engine factory. */
internal object NativeAdapterContract {
    const val BASE="com.dragon.read.component.shortvideo.impl.v2.view.adapter."
    data class Binding(val adapter:Class<*>,val handler:Class<*>,val wrapper:Class<*>,
                       val getHandler:Method,val activeWrapper:Field,val context:Field)
    private val key=NativeContractRegistry.Key("native-adapter",Binding::class.java)
    @Synchronized fun resolve(loader:ClassLoader):Binding? {
        NativeContractRegistry.get(loader,key)?.let { return it }
        val result=runCatching {
            val profile=NativeRuntimeProfile.family(loader)
            require(profile!=NativeRuntimeProfile.Family.UNKNOWN)
            val modern=profile==NativeRuntimeProfile.Family.MODERN
            val adapter=Class.forName(BASE+"a",false,loader)
            val handler=Class.forName(BASE+"PlayerHandlerExt",false,loader)
            val wrapper=NativeHostContractResolver.resolve(loader)?.wrapperInterface
                ?: Class.forName(if(modern)"sc5.f" else "l65.f",false,loader)
            val getter=ClassMemberIndex.declaredMethods(adapter).single {
                it.returnType==handler && it.parameterCount==0 && !Modifier.isStatic(it.modifiers) &&
                    !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic
            }.apply { isAccessible=true }
            val field=handler.getDeclaredField("f").apply {
                require(type==wrapper && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val context=ContractResolver.typedField(adapter,Context::class.java)
                ?: adapter.getDeclaredField("l").apply {
                    require(type==Context::class.java && !Modifier.isStatic(modifiers));isAccessible=true
                }
            Binding(adapter,handler,wrapper,getter,field,context)
        }.getOrNull() ?: return null
        return NativeContractRegistry.put(loader,key,result)
    }
}
