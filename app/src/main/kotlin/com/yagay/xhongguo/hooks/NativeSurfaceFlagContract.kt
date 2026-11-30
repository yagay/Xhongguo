package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Surface flag read/write roles. Unknown families require the joined exit
 * role, exact setter body and independent normal render attachment evidence. */
internal object NativeSurfaceFlagContract {
    data class ChildFlag(val holder:Field,val value:Field)
    data class Binding(val owner:Class<*>,val setter:Method,val flag:Field,val child:ChildFlag?=null) {
        fun canRoundTrip(wrapper:Any):Boolean {
            val fields=child ?: return true
            val holder=fields.holder.get(wrapper) ?: return true
            val current=flag.getBoolean(wrapper)
            return SurfaceFlagRoles.reversibleBaseline(current,fields.value.getBoolean(holder)) &&
                fields.holder.get(wrapper)===holder && flag.getBoolean(wrapper)==current
        }
    }
    private val key=NativeContractRegistry.Key("surface-flag-dex",Binding::class.java)
    private fun desc(type:Class<*>)="L"+type.name.replace('.','/')+";"
    fun correspondsToExit(loader:ClassLoader,m:SurfaceFlagRoles.Match):Boolean {
        val family=NativeFamilyContract.resolve(loader)
        val host=NativeHostContractResolver.resolve(loader)
        val exit=NativeSeriesExitContract.semanticNoSurface(loader)
        return if(exit!=null && host!=null)
            m.owner==host.wrapper.name && exit.name==m.setter && exit.declaringClass==host.wrapperInterface
        else family!=null && m.owner==family.host.wrapper && m.setter==family.series.noSurface
    }
    fun accept(loader:ClassLoader,m:SurfaceFlagRoles.Match):Boolean {
        val b=runCatching {
            require(correspondsToExit(loader,m))
            val owner=Class.forName(m.owner,false,loader)
            val host=NativeHostContractResolver.resolve(loader)
            val family=NativeFamilyContract.resolve(loader)
            val iface=host?.wrapperInterface ?: Class.forName(requireNotNull(family).host.iface,false,loader)
            require(iface.isAssignableFrom(owner))
            val bool=Boolean::class.javaPrimitiveType!!
            val setter=NativeMethodRole.concrete(owner,m.setter,Void.TYPE,bool)
            NativeMethodRole.interfaceDispatch(iface,m.setter,Void.TYPE,bool)
            val flag=owner.getDeclaredField(m.flag).apply {
                require(type==bool && !Modifier.isStatic(modifiers) && !isSynthetic);isAccessible=true
            }
            val child=owner.getDeclaredField(m.holder)
            require(!Modifier.isStatic(child.modifiers) && !child.isSynthetic && desc(child.type)==m.holderType && !child.type.isPrimitive)
            val childFlag=child.type.getDeclaredField(m.holderFlag)
            require(childFlag.type==bool && !Modifier.isStatic(childFlag.modifiers))
            child.isAccessible=true
            childFlag.isAccessible=true
            Binding(owner,setter,flag,ChildFlag(child,childFlag))
        }.getOrNull() ?: return false
        NativeContractRegistry.put(loader,key,b)
        return true
    }
    fun resolve(loader:ClassLoader):Binding? {
        val family=NativeFamilyContract.resolve(loader) ?: return null
        NativeContractRegistry.get(loader,key)?.let { if(it.owner.name==family.host.wrapper && it.setter.name==family.series.noSurface)return it }
        return runCatching {
            val owner=Class.forName(family.host.wrapper,false,loader)
            val bool=Boolean::class.javaPrimitiveType!!
            val method=NativeMethodRole.concrete(owner,family.series.noSurface,Void.TYPE,bool)
            val flag=owner.getDeclaredField(if(NativeRuntimeProfile.modern(loader))"U" else "S").apply {
                require(type==bool && !Modifier.isStatic(modifiers));isAccessible=true
            }
            Binding(owner,method,flag)
        }.getOrNull()
    }
    fun resolveForContinuity(loader:ClassLoader):Binding? {
        if(NativeFamilyContract.resolve(loader)!=null)return resolve(loader)?.copy(child=null)
        val flag=NativeContractRegistry.get(loader,key) ?: return null
        val host=NativeHostContractResolver.resolve(loader) ?: return null
        val attach=NativeRenderAttachContract.resolve(loader) ?: return null
        val exit=NativeSeriesExitContract.semanticNoSurface(loader) ?: return null
        if(flag.owner!=host.wrapper || attach.attach.declaringClass!=host.wrapper ||
            exit.declaringClass!=host.wrapperInterface || exit.name!=flag.setter.name || flag.child==null)return null
        return flag
    }
}
