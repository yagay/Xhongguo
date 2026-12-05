package com.yagay.xhongguo.hooks

import android.widget.FrameLayout
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Normal attach roles are proven by the APK, then checked against the actual
 * host interface. The joined host/holder operands provide a scoped transfer
 * prerequisite, not general authorization for other native writes. */
internal object NativeRenderAttachContract {
    data class Match(val owner:String,val bind:String,val attach:String,val mode:String,val factory:String,val setter:String,
                     val hostField:String,val holderField:String) {
        fun encode()=listOf(owner,bind,attach,mode,factory,setter,hostField,holderField).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==8 && p.all { it.isNotBlank() && it.length<=512 } && p[6]!=p[7])
                    Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7]) else null
            }
        }
    }
    data class Binding(val attach:Method,val mode:Field,val factory:Method,val setter:Method)
    private val key=NativeContractRegistry.Key("render-attach-dex",Binding::class.java)
    private fun build(loader:ClassLoader,m:Match):Binding {
        val h=requireNotNull(NativeHostContractResolver.resolve(loader))
        require(h.wrapper.name==m.owner && h.bind.name==m.bind && h.host.name==m.hostField && h.holder.name==m.holderField)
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
        return NativeContractRegistry.accept(loader,key,b)
    }
    fun verified(loader:ClassLoader):Binding?=NativeContractRegistry.get(loader,key)
    /** The shared bind was proven to obtain a holder from the passed host,
     * and the factory itself writes that exact host argument. The live
     * reflective fields must correspond to both operands before mutation. */
    fun authorizes(loader:ClassLoader,bind:Method,modeSetter:Method?):Boolean {
        val b=verified(loader) ?: return false
        val h=NativeHostContractResolver.resolve(loader) ?: return false
        return h.bind==bind && modeSetter==b.setter && b.attach.declaringClass==h.wrapper &&
            b.factory.declaringClass==h.wrapper && b.setter.declaringClass==h.holder.type
    }
}
