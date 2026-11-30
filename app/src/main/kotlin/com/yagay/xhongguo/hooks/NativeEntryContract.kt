package com.yagay.xhongguo.hooks

import android.content.Context
import android.os.Bundle
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** DEX-backed native entry contract. The audited profile is only a startup
 * fast path; unknown versions must supply the complete semantic role chain. */
internal object NativeEntryContract {
    data class Binding(val access:NativeAdapterContract.Binding,val engine:NativeHostRead,
        val open:Method,val pause:Method,val cache:Method,val restore:Method) {
        fun samePhysical(other:Binding)=access==other.access && open==other.open &&
            pause==other.pause && cache==other.cache && restore==other.restore
    }
    private val key=NativeContractRegistry.Key("native-entry-dex",Binding::class.java)
    private fun method(type:Class<*>,name:String,result:Class<*>,vararg params:Class<*>)=
        type.getDeclaredMethod(name,*params).apply {
            require(returnType==result && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers) && !isBridge && !isSynthetic)
            isAccessible=true
        }
    private fun methods(loader:ClassLoader,access:NativeAdapterContract.Binding,engine:NativeHostRead,
        open:String,pause:String,cache:String,restore:String):Binding {
        val feed=Class.forName(NativeAdapterContract.BASE+"e",false,loader)
        require(access.adapter.isAssignableFrom(feed))
        val bool=Boolean::class.javaPrimitiveType!!
        return Binding(access,engine,method(feed,open,Void.TYPE,bool,String::class.java,Bundle::class.java,
            bool,java.lang.Integer::class.java,java.lang.Boolean::class.java,java.lang.Boolean::class.java),
            method(access.adapter,pause,Void.TYPE),method(access.adapter,cache,Void.TYPE,Integer.TYPE,
                String::class.java,String::class.java,bool,bool),method(access.adapter,restore,bool,bool))
    }
    fun accept(loader:ClassLoader,match:NativeEntryRoles.Match):Boolean {
        val result=runCatching {
            val adapter=Class.forName(SwipeReleaseRoles.ADAPTER,false,loader)
            val handler=Class.forName(SwipeReleaseRoles.HANDLER,false,loader)
            val host=requireNotNull(NativeHostContractResolver.resolve(loader))
            val player=host.wrapperInterface
            require(match.access.player=="L"+player.name.replace('.','/')+";")
            fun field(owner:Class<*>,name:String,type:Class<*>)=owner.getDeclaredField(name).apply {
                require(this.type==type && !Modifier.isStatic(modifiers) && !isSynthetic);isAccessible=true
            }
            val access=NativeAdapterContract.Binding(adapter,handler,player,method(adapter,match.access.getter,handler),
                field(handler,match.access.current,player),field(adapter,match.context,Context::class.java))
            methods(loader,access,host.engineRead(),match.open,match.pause,match.cache,match.restore)
        }.getOrNull() ?: return false
        NativeContractRegistry.put(loader,key,result)
        NativeAdapterContract.publish(loader,result.access)
        return true
    }
    fun resolve(loader:ClassLoader):Binding? {
        NativeContractRegistry.get(loader,key)?.let { return it }
        return runCatching {
            val profile=requireNotNull(NativeFamilyContract.resolve(loader))
            val access=requireNotNull(NativeAdapterContract.resolve(loader))
            val engine=NativeHostContractResolver.engineRead(loader,
                if(NativeRuntimeProfile.reference(loader))ReferenceHostContract.resolve(loader,true).engine else null)
            methods(loader,access,engine,profile.entry.open,profile.entry.pause,profile.entry.cache,"Y4")
        }.getOrNull()
    }
}
