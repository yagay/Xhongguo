package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The actual home drawer callbacks that share one native resume flag. */
internal object MainDrawerContract {
    data class Match(val owner:String,val activity:String,val resume:String) {
        fun encode()=listOf(owner,activity,resume).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==3 && p.all { it.isNotBlank() && it.length<=512 })Match(p[0],p[1],p[2]) else null
            }
        }
    }
    data class Binding(val activity:Field,val resume:Field,val opened:Method,val closed:Method)
    private val key=NativeContractRegistry.Key("main-drawer",Binding::class.java)

    fun accept(loader:ClassLoader,match:Match):Boolean = runCatching {
        val type=Class.forName(match.owner,false,loader)
        fun field(name:String,kind:Class<*>)=type.getDeclaredField(name).apply {
            require(this.type==kind && !Modifier.isStatic(modifiers) && !isSynthetic);isAccessible=true
        }
        val opened=NativeMethodRole.concrete(type,"onDrawerOpened",Void.TYPE,View::class.java)
        val closed=NativeMethodRole.concrete(type,"onDrawerClosed",Void.TYPE,View::class.java)
        NativeContractRegistry.put(loader,key,Binding(field(match.activity,Activity::class.java),
            field(match.resume,java.lang.Boolean.TYPE), opened,closed))
        true
    }.getOrDefault(false)

    fun resolve(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
}
