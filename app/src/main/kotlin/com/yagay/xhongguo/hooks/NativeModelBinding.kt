package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Read-only observer contract for the native bindVideoData transaction. */
internal object NativeModelBinding {
    data class Match(val owner:String,val method:String,val field:String) {
        fun encode()=listOf(owner,method,field).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==3 && p.none { it.isBlank() })Match(p[0],p[1],p[2]) else null
            }
        }
    }
    data class Binding(val engine:Field,val model:Field,val method:Method)
    private val bindings=object:LinkedHashMap<ClassLoader,Binding>(2,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<ClassLoader,Binding>)=size>4
    }
    @Synchronized fun accept(loader:ClassLoader,match:Match):Boolean {
        val result=runCatching {
            val host=NativeHostContractResolver.resolve(loader) ?: error("host")
            require(host.wrapper.name==match.owner)
            val model=Class.forName(NativeHookContract.VIDEO,false,loader)
            val field=ContractResolver.typedField(host.wrapper,model) ?: error("model field")
            require(field.name==match.field)
            val method=host.wrapper.getDeclaredMethod(match.method,model).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers) &&
                    !Modifier.isAbstract(modifiers) && !isBridge && !isSynthetic)
                isAccessible=true
            }
            Binding(host.engine,field,method)
        }.getOrNull() ?: return false
        bindings[loader]=result
        return true
    }
    @Synchronized fun current(loader:ClassLoader)=bindings[loader]
}
