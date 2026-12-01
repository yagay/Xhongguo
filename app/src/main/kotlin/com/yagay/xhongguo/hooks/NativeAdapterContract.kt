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
    private val semantic=NativeContractRegistry.Key("native-adapter-dex",Binding::class.java)
    fun claim(binding:Binding)=NativeContractRegistry.claim(semantic,binding)
    fun resolve(loader:ClassLoader):Binding? = NativeContractRegistry.get(loader,semantic)
}
