package com.yagay.xhongguo.hooks

import android.view.SurfaceView
import android.view.TextureView
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Renderer mode storage derived from the native helpers and their constructor writes. */
internal object NativeRendererModes {
    val configArgs=listOf("I","Ljava/lang/Integer;","F")

    data class Match(val holder:String,val surface:String,val surfaceField:String,val texture:String,val textureField:String,
                     val helper:String,val oldHelper:String,val oldMode:String,val newHelper:String,val configField:String,
                     val config:String,val mode:String,val extra:String,val ratio:String) {
        fun encode()=listOf(holder,surface,surfaceField,texture,textureField,helper,oldHelper,oldMode,newHelper,configField,
            config,mode,extra,ratio).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=14 || p.any { it.isBlank() || it.length>512 })return null
                val types=listOf(0,1,3,5,6,8,10)
                if(types.any { !p[it].startsWith("L") || !p[it].endsWith(";") } ||
                    types.map { p[it] }.distinct().size!=types.size || p.takeLast(3).distinct().size!=3)return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9],p[10],p[11],p[12],p[13])
            }
        }
    }

    data class Binding(val surfaceHelper:Field,val textureHelper:Field,val oldMode:Field,val newModeConfig:Field,
                       val configMode:Field,val configExtra:Field,val configRatio:Field,val configCtor:Constructor<*>)
    private val key=NativeContractRegistry.Key("renderer-modes",Binding::class.java)

    fun accept(loader:ClassLoader,m:Match):Boolean=runCatching {
        fun type(desc:String)=Class.forName(desc.removePrefix("L").removeSuffix(";").replace('/','.'),false,loader)
        fun field(owner:Class<*>,name:String,kind:Class<*>)=owner.getDeclaredField(name).apply {
            require(type==kind && !Modifier.isStatic(modifiers));isAccessible=true
        }
        val host=requireNotNull(NativeHostContractResolver.resolve(loader))
        require(DexTypeDescriptor.of(host.holder.type)==m.holder)
        val surface=type(m.surface);val texture=type(m.texture);val helper=type(m.helper)
        val old=type(m.oldHelper);val modern=type(m.newHelper);val config=type(m.config)
        require(SurfaceView::class.java.isAssignableFrom(surface) && TextureView::class.java.isAssignableFrom(texture) &&
            helper.isInterface && helper.isAssignableFrom(old) && helper.isAssignableFrom(modern))
        val b=Binding(field(surface,m.surfaceField,helper),field(texture,m.textureField,helper),field(old,m.oldMode,Integer.TYPE),
            field(modern,m.configField,config),field(config,m.mode,Integer.TYPE),field(config,m.extra,java.lang.Integer::class.java),
            field(config,m.ratio,java.lang.Float.TYPE),config.getDeclaredConstructor(Integer.TYPE,java.lang.Integer::class.java,
                java.lang.Float.TYPE).apply { isAccessible=true })
        NativeContractRegistry.put(loader,key,b)
        true
    }.getOrDefault(false)

    fun resolve(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
}
