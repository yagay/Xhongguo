package com.yagay.xhongguo.hooks

import android.os.Bundle
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native series manager contract: verify host, manager and both exit setters before handoff. */
internal object NativeSeriesExitContract {
    class Binding(val managerField:Field,val wrapper:Field,val model:Field,
        val engine:NativeHostRead,val host:NativeHostRead,
        val audioMode:Method,val withoutSurface:Method,val pause:Method,val resume:Method,val release:Method,
        val adapter:Method,val handler:Method,val handlerWrapper:Field,val vid:Field,val seriesId:Field,
        val episodesId:Field,val queue:Field,val position:Field,val finish:Method,val prepare:Method,val fragmentContext:Field,
        val launchContext:Method,val launchBundle:Field,val extras:Method,val exit:Method,val canExit:Method,
        val next:Method,val previous:Method?,val audioExtras:Boolean) {
        val manager:Any get()=managerField.get(null) ?: error("native audio manager missing")
        private fun members()=listOf(managerField,wrapper,model,audioMode,withoutSurface,pause,resume,release,adapter,handler,
            handlerWrapper,vid,seriesId,episodesId,queue,position,finish,prepare,fragmentContext,launchContext,launchBundle,extras,exit,canExit,next,previous)
        fun samePhysical(other:Binding)=members()==other.members() && audioExtras==other.audioExtras &&
            engine.samePhysical(other.engine) && host.samePhysical(other.host)
    }
    private val key=NativeContractRegistry.Key("series-exit-dex",Binding::class.java)
    private fun load(loader:ClassLoader,desc:String)=Class.forName(desc.removePrefix("L").removeSuffix(";").replace('/','.'),false,loader)
    private fun method(type:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        NativeMethodRole.concrete(type,name,result,*args)
    private fun dispatch(type:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        NativeMethodRole.interfaceDispatch(type,name,result,*args)
    private fun field(type:Class<*>,name:String,expected:Class<*>,static:Boolean=false)=type.getDeclaredField(name).apply {
        require(this.type==expected && Modifier.isStatic(modifiers)==static && !isSynthetic);isAccessible=true
    }
    private fun build(loader:ClassLoader,m:SeriesExitRoles.Match):Binding {
        val t=m.transfer;val mg=t.manager;val ctx=t.context
        val host=requireNotNull(NativeHostContractResolver.resolve(loader))
        val audioExtras=t.exitResult=="Z"
        val player=load(loader,mg.player)
        require(player==host.wrapperInterface && t.bind==host.interfaceBind.name)
        val manager=load(loader,mg.owner)
        val series=Class.forName(NativeHookContract.SERIES,false,loader)
        val fragment=Class.forName(NativeHookContract.FRAGMENT,false,loader)
        val base=Class.forName("com.dragon.read.component.shortvideo.impl.AbsSeriesFragment",false,loader)
        val adapter=Class.forName(SwipeReleaseRoles.ADAPTER,false,loader)
        val seriesAdapter=Class.forName(NativeAdapterContract.BASE+"f",false,loader)
        val handler=Class.forName(SwipeReleaseRoles.HANDLER,false,loader)
        val video=Class.forName(NativeHookContract.VIDEO,false,loader)
        val context=load(loader,ctx.type);val contextOwner=load(loader,ctx.accessorOwner)
        val contextResult=load(loader,ctx.result);val bundleOwner=load(loader,ctx.bundleOwner)
        require(contextOwner.isAssignableFrom(context) &&
            (bundleOwner.isAssignableFrom(contextResult) || contextResult.isAssignableFrom(bundleOwner)) &&
            adapter.isAssignableFrom(seriesAdapter) && base.isAssignableFrom(fragment))
        // Newer native fragment accessors delegate through the typed base
        // adapter API. Confirm that the physical owner still exposes it.
        require(base.declaredFields.any { it.type==adapter && !Modifier.isStatic(it.modifiers) })
        require(base.declaredMethods.any { it.parameterCount==0 && it.returnType==adapter &&
            !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) })
        val bool=Boolean::class.javaPrimitiveType!!
        return Binding(field(manager,mg.singleton,manager,true),field(manager,mg.wrapper,player,true),field(manager,mg.model,video,true),
            host.engineRead(),host.hostRead(),
            dispatch(player,t.radio,Void.TYPE,bool),dispatch(player,t.noSurface,Void.TYPE,bool),
            method(manager,"pause",Void.TYPE),method(manager,"resume",Void.TYPE),method(manager,"release",Void.TYPE),
            method(fragment,t.adapter,seriesAdapter),method(adapter,t.getter,handler),field(handler,t.current,player),
            field(video,"vid",String::class.java),field(video,"seriesId",String::class.java),field(video,"episodesId",String::class.java),
            field(manager,mg.queue,List::class.java,true),field(manager,t.position,Integer.TYPE,true),method(series,"finish",Void.TYPE),method(fragment,t.prepare,Void.TYPE),
            field(base,ctx.field,context),if(contextOwner.isInterface)dispatch(contextOwner,ctx.accessor,contextResult) else method(contextOwner,ctx.accessor,contextResult),field(bundleOwner,ctx.bundleField,Bundle::class.java),
            method(series,m.extras,Bundle::class.java),method(fragment,t.exit,if(t.exitResult=="Z")bool else Void.TYPE),method(fragment,t.canExit,bool),
            method(manager,"playNext",Void.TYPE),m.previous?.let { method(manager,it,Void.TYPE) },audioExtras)
    }
    fun accept(loader:ClassLoader,match:SeriesExitRoles.Match):Boolean {
        val b=runCatching { build(loader,match) }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,b) { old,new->old.samePhysical(new) }
    }
    fun semanticNoSurface(loader:ClassLoader):Method?=NativeContractRegistry.get(loader,key)?.withoutSurface
    private fun dynamicReady(loader:ClassLoader,binding:Binding):Boolean {
        if(!binding.audioExtras)return false
        val host=NativeHostContractResolver.resolve(loader) ?: return false
        val attach=NativeRenderAttachContract.verified(loader) ?: return false
        val flag=NativeSurfaceFlagContract.verified(loader) ?: return false
        val radio=NativeRadioModeContract.resolve(loader) ?: return false
        return attach.attach.declaringClass==host.wrapper && flag.owner==host.wrapper && flag.child!=null &&
            radio.declaringClass==host.wrapper && radio.name==binding.audioMode.name &&
            flag.setter.name==binding.withoutSurface.name && binding.audioMode.declaringClass==host.wrapperInterface &&
            binding.withoutSurface.declaringClass==host.wrapperInterface
    }
    fun resolve(loader:ClassLoader):Binding? = NativeContractRegistry.get(loader,key)?.takeIf { dynamicReady(loader,it) }
}
