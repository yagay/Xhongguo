package com.yagay.xhongguo.hooks

import android.widget.FrameLayout
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Normal attach roles are proven by the APK, then checked against the actual
 * host interface. This is an observation contract, not mutation authorization. */
internal object NativeRenderAttachContract {
    data class Match(val owner:String,val bind:String,val attach:String,val mode:String,val factory:String,val setter:String) {
        fun encode()=listOf(owner,bind,attach,mode,factory,setter).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==6 && p.all { it.isNotBlank() && it.length<=512 })Match(p[0],p[1],p[2],p[3],p[4],p[5]) else null
            }
        }
    }
    data class Binding(val attach:Method,val mode:Field,val factory:Method,val setter:Method)
    private val key=NativeContractRegistry.Key("render-attach-dex",Binding::class.java)
    private fun build(loader:ClassLoader,m:Match):Binding {
        val h=requireNotNull(NativeHostContractResolver.resolve(loader))
        require(h.wrapper.name==m.owner && h.bind.name==m.bind)
        val holder=h.holder.type
        val model=Class.forName(NativeHookContract.VIDEO,false,loader)
        fun method(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
            owner.getDeclaredMethod(name,*args).apply {
                require(returnType==result && !Modifier.isStatic(modifiers) && !isBridge && !isSynthetic)
                isAccessible=true
            }
        val mode=h.wrapper.getDeclaredField(m.mode).apply {
            require(type==Integer.TYPE && !Modifier.isStatic(modifiers));isAccessible=true
        }
        return Binding(method(h.wrapper,m.attach,Void.TYPE,FrameLayout::class.java,Integer.TYPE,model),
            mode,method(h.wrapper,m.factory,holder,FrameLayout::class.java),method(holder,m.setter,Void.TYPE,Integer.TYPE))
    }
    fun accept(loader:ClassLoader,m:Match):Boolean {
        val b=runCatching { build(loader,m) }.getOrNull() ?: return false
        NativeContractRegistry.put(loader,key,b)
        return true
    }
    fun resolve(loader:ClassLoader):Binding? {
        NativeContractRegistry.get(loader,key)?.let { return it }
        if(!NativeRuntimeProfile.modern(loader))return null
        val h=NativeFamilyContract.modern.host
        return runCatching { build(loader,Match(h.wrapper,h.bind,"A","A","a0","a")) }.getOrNull()
    }
}
