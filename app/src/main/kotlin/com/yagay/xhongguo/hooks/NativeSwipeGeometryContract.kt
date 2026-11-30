package com.yagay.xhongguo.hooks

import java.lang.reflect.Method
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Read-only binding from the cache call inside the actual native bind. */
internal object NativeSwipeGeometryContract {
    data class Binding(val bind:Method,val lookup:Method,val model:Field,val width:Field,val height:Field)
    private val key=NativeContractRegistry.Key("swipe-geometry",Binding::class.java)
    fun get(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
    fun accept(loader:ClassLoader,m:SwipeGeometryRoles.Match):Boolean {
        val b=resolve(loader,m) ?: return false
        NativeContractRegistry.put(loader,key,b);return true
    }
    fun verifiedModern(loader:ClassLoader)=if(NativeRuntimeProfile.modern(loader))
        resolve(loader,SwipeGeometryRoles.Match("ww4.v","f","b","c")) else null
    private fun resolve(loader:ClassLoader,m:SwipeGeometryRoles.Match):Binding?=runCatching {
        fun load(n:String)=Class.forName(n,false,loader)
        val adapter=load(SwipeReleaseRoles.ADAPTER)
        val holder=load("com.dragon.read.recyler.AbsRecyclerViewHolder")
        val repo=load(SwipeGeometryRoles.REPO)
        val info=load(m.info)
        val model=load("com.ss.ttvideoengine.model.VideoModel")
        val bind=adapter.getDeclaredMethod("onBindViewHolder",holder,Integer.TYPE).apply {
            require(returnType==Void.TYPE && !isBridge && !isSynthetic && !Modifier.isStatic(modifiers))
        }
        val lookup=repo.getDeclaredMethod(m.lookup,String::class.java,Boolean::class.javaPrimitiveType).apply {
            require(returnType==info && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
        }
        val modelField=ContractResolver.typedField(info,model) ?: error("model field ambiguous")
        fun dimension(n:String)=info.getDeclaredField(n).apply {
            require(type==Integer.TYPE && !Modifier.isStatic(modifiers));isAccessible=true
        }
        Binding(bind,lookup,modelField,dimension(m.width),dimension(m.height))
    }.getOrNull()
}
