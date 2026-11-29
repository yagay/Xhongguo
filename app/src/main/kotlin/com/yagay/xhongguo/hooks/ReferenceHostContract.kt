package com.yagay.xhongguo.hooks

import android.widget.FrameLayout
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Shared core for the audited reference host. Ownership, exit and render
 * transactions still require their own version-specific business contracts.
 * This deliberately does not authorize a new version's Surface transfer. */
internal object ReferenceHostContract {
    data class Core(val wrapper:Class<*>,val holder:Class<*>,val engine:Method,val host:Method,val bind:Method)
    private val cached=java.util.WeakHashMap<Class<*>,java.lang.ref.WeakReference<Core>>()
    @Synchronized fun resolve(loader:ClassLoader,interfaceOwner:Boolean=false):Core {
        val wrapper=Class.forName(if(interfaceOwner)NativeFamilyContract.reference.host.iface else NativeFamilyContract.reference.host.wrapper,false,loader)
        cached[wrapper]?.get()?.let { return it }
        val holder=Class.forName(NativeFamilyContract.reference.host.holder,false,loader)
        val engineType=Class.forName(NativeHookContract.ENGINE,false,loader)
        val bool=Boolean::class.javaPrimitiveType!!
        fun verified(name:String,result:Class<*>,vararg args:Class<*>):Method {
            // Exact reference name first to preserve known live behavior;
            // resolve only a unique equivalent typed signature when absent.
            val matches=wrapper.declaredMethods.filter { it.returnType==result &&
                it.parameterTypes.toList()==args.toList() &&
                !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }
            return (matches.singleOrNull { it.name==name } ?: matches.single()).apply { isAccessible=true }
        }
        val core=Core(wrapper,holder,verified("I",engineType),verified("D",FrameLayout::class.java),
            verified(NativeFamilyContract.reference.host.bind,Void.TYPE,FrameLayout::class.java,holder,bool,bool,bool,java.lang.Integer::class.java))
        cached[wrapper]=java.lang.ref.WeakReference(core)
        return core
    }
    fun holderField(core:Core):Field =
        ContractResolver.typedField(core.wrapper,core.holder)
            ?: core.wrapper.getDeclaredField("g").apply {
                require(type==core.holder && !Modifier.isStatic(modifiers));isAccessible=true
            }
}
