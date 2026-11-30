package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Dynamic DEX evidence is revalidated against the actual loaded classes.
 * Only existing verified modern family may modify its release policy. */
internal object NativeSwipeReleaseContract {
    data class Binding(val adapter:Class<*>,val handler:Class<*>,val player:Class<*>,val mode:Class<*>,
        val wrapper:Class<*>,val engine:Field,val current:Field,val next:Field,
        val handlerLazy:Field,val getHandler:Method,val pending:Field,val callback:Field,
        val reset:Method,val switch:Method,val config:Class<*>,val configLazy:Field,
        val lookup:Method,val create:Method)
    private val key=NativeContractRegistry.Key("swipe-release",Binding::class.java)
    fun get(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
    fun accept(loader:ClassLoader,m:SwipeReleaseRoles.Match):Boolean {
        val b=resolve(loader,m) ?: return false
        NativeContractRegistry.put(loader,key,b)
        return true
    }
    fun verifiedModern(loader:ClassLoader):Binding? {
        if(!NativeRuntimeProfile.modern(loader))return null
        // Preserve the existing verified 74767 route until the asynchronous
        // semantic index is available. Never borrow this for unknown families.
        return resolve(loader,SwipeReleaseRoles.Match("O0","c","E3","B","f","g","P","Q","b",
            "com.dragon.read.component.shortvideo.impl.prepare.c","b","b"))
    }
    private fun resolve(loader:ClassLoader,m:SwipeReleaseRoles.Match):Binding?=runCatching {
        fun load(n:String)=Class.forName(n,false,loader)
        val adapter=load(SwipeReleaseRoles.ADAPTER)
        val handler=load(SwipeReleaseRoles.HANDLER)
        val mode=load(handler.name+"\$PlayerReleaseMode")
        val host=requireNotNull(NativeHostContractResolver.resolve(loader))
        val player=host.wrapperInterface
        val wrapper=host.wrapper
        require(mode.isEnum && mode.enumConstants.map { (it as Enum<*>).name }.containsAll(listOf("IMMEDIATE","CUSTOM_DELAY")))
        val config=load(SwipeReleaseRoles.CONFIG)
        fun field(owner:Class<*>,name:String,validate:(Field)->Boolean)=owner.getDeclaredField(name).apply {
            require(validate(this));isAccessible=true
        }
        fun instance(owner:Class<*>,name:String,type:Class<*>)=field(owner,name) {
            it.type==type && !Modifier.isStatic(it.modifiers)
        }
        fun method(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=owner.getDeclaredMethod(name,*args).apply {
            require(returnType==result && !Modifier.isAbstract(modifiers) && !Modifier.isStatic(modifiers) && !isBridge && !isSynthetic)
            isAccessible=true
        }
        val lazyType=load("kotlin.Lazy")
        val current=instance(handler,m.current,player)
        val next=instance(handler,m.next,player)
        require(current!=next && player.methods.any { it.name=="release" && it.parameterCount==0 && it.returnType==Void.TYPE })
        val handlerLazy=instance(adapter,m.handlerLazy,lazyType)
        val getHandler=method(adapter,m.getter,handler)
        val pending=instance(adapter,m.pending,player)
        val callback=field(adapter,m.callback) { Runnable::class.java.isAssignableFrom(it.type) && !Modifier.isStatic(it.modifiers) }
        val bool=Boolean::class.javaPrimitiveType!!
        val reset=method(adapter,m.reset,Void.TYPE,bool)
        val switch=method(handler,m.switch,player,Integer.TYPE,String::class.java,mode)
        val configLazy=field(config,m.configLazy) { it.type==lazyType && Modifier.isStatic(it.modifiers) }
        instance(config,"enable",bool)
        instance(config,"timeoutMs",java.lang.Long.TYPE)
        config.getDeclaredConstructor(bool,java.lang.Long.TYPE)
        val lookup=method(load(m.lookupOwner),m.lookup,player,String::class.java,bool)
        val create=method(handler,m.create,wrapper)
        Binding(adapter,handler,player,mode,wrapper,host.engine,current,next,handlerLazy,getHandler,pending,callback,
            reset,switch,config,configLazy,lookup,create)
    }.getOrNull()
}
