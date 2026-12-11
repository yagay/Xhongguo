package com.yagay.xhongguo.hooks

import android.util.Size
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** A measure/result binding, intentionally not a playback-host or display-mode binding. */
internal object NativeRendererGeometry {
    const val ROUTE="renderer-geometry"
    data class Match(val surface:String,val surfaceField:String,val texture:String,val textureField:String,
        val helper:String,val method:String,val result:String,val placement:String,val implementations:List<String>) {
        val direct:Boolean get()=implementations.singleOrNull()==helper
        fun encode()=(listOf(surface,surfaceField,texture,textureField,helper,method,result,placement)+implementations).joinToString("|")
        companion object {
            fun decode(raw:String):Match? {
                val p=raw.split('|')
                if(p.size !in 9..12 || p.any { it.isBlank() || it.length>512 })return null
                val implementations=p.drop(8)
                val direct=implementations.singleOrNull()==p[4]
                val types=listOf(p[0],p[2],p[4],p[6])+(if(direct)emptyList() else implementations)
                if(types.any { !it.startsWith("L") || !it.endsWith(";") } || types.distinct().size!=types.size)return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],implementations)
            }
        }
    }
    data class Helper(val type:Class<*>,val geometry:Method,val video:Method?,val view:Field)
    data class Binding(val renderers:List<Field>,val helpers:List<Helper>,
        val result:Class<*>,val placement:Field,val constructor:Constructor<*>,
        val rendererVideo:Map<Class<*>,Method>)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun resolve(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
    fun accept(loader:ClassLoader,m:Match):Boolean=runCatching {
        require(Match.decode(m.encode())==m)
        fun type(value:String)=Class.forName(value.substring(1,value.length-1).replace('/','.'),false,loader)
        fun field(owner:Class<*>,name:String,kind:Class<*>)=owner.getDeclaredField(name).apply {
            require(this.type==kind && !Modifier.isStatic(modifiers));isAccessible=true
        }
        fun valid(method:Method,result:Class<*>)=method.apply {
            require(returnType==result && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers) && !isSynthetic && !isBridge)
            isAccessible=true
        }
        val helper=type(m.helper)
        val result=type(m.result)
        if(m.direct)require(Modifier.isFinal(helper.modifiers) && !helper.isInterface)
        else require(helper.isInterface && helper.getMethod(m.method).returnType==result)
        require(result.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.let {
            it.size==3 && it.all { f->f.type==Integer.TYPE && Modifier.isFinal(f.modifiers) }
        })
        val surface=type(m.surface);val texture=type(m.texture)
        require(SurfaceView::class.java.isAssignableFrom(surface) && TextureView::class.java.isAssignableFrom(texture))
        val bindings=m.implementations.map {
            val impl=type(it);require(helper.isAssignableFrom(impl))
            val view=ContractResolver.typedField(impl,View::class.java) ?: error("renderer owner ambiguous")
            require(Modifier.isFinal(view.modifiers))
            val video=if(m.direct)null else valid(impl.getMethod("getVideoSize"),Size::class.java)
            Helper(impl,valid(impl.getDeclaredMethod(m.method),result),video,view)
        }
        val constructor=result.getDeclaredConstructor(Integer.TYPE,Integer.TYPE,Integer.TYPE).apply { isAccessible=true }
        val rendererFields=listOf(field(surface,m.surfaceField,helper),field(texture,m.textureField,helper))
        val rendererVideo=if(m.direct)rendererFields.associate { f->
            require(Modifier.isFinal(f.modifiers))
            f.declaringClass to valid(f.declaringClass.getDeclaredMethod("getVideoSize"),Size::class.java)
        } else emptyMap()
        NativeContractRegistry.accept(loader,key,Binding(rendererFields,
            bindings,result,field(result,m.placement,Integer.TYPE),constructor,rendererVideo))
    }.getOrDefault(false)
}
