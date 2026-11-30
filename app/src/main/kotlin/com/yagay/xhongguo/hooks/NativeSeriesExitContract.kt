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
        val episodesId:Field,val queue:Field,val finish:Method,val prepare:Method,val fragmentContext:Field,
        val launchContext:Method,val launchBundle:Field,val extras:Method,val exit:Method,val canExit:Method,
        val next:Method,val previous:Method?,val audioExtras:Boolean,val referenceSafe:Boolean) {
        val manager:Any get()=managerField.get(null) ?: error("native audio manager missing")
        private fun members()=listOf(managerField,wrapper,model,audioMode,withoutSurface,pause,resume,release,adapter,handler,
            handlerWrapper,vid,seriesId,episodesId,queue,finish,prepare,fragmentContext,launchContext,launchBundle,extras,exit,canExit,next,previous)
        fun samePhysical(other:Binding)=members()==other.members() && audioExtras==other.audioExtras
    }
    private val key=NativeContractRegistry.Key("series-exit-dex",Binding::class.java)
    private val fallback=NativeContractRegistry.Key("series-exit-audited",Binding::class.java)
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
        val host=NativeHostContractResolver.resolve(loader)
        val reference=NativeRuntimeProfile.reference(loader)
        val audioExtras=t.exitResult=="Z"
        val ref=if(reference)ReferenceHostContract.resolve(loader,true) else null
        val player=load(loader,mg.player)
        require(player==(host?.wrapperInterface ?: ref?.wrapper) && t.bind==(host?.interfaceBind?.name ?: ref?.bind?.name))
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
        require(contextOwner.isAssignableFrom(context) && bundleOwner.isAssignableFrom(contextResult) &&
            adapter.isAssignableFrom(seriesAdapter) && base.isAssignableFrom(fragment))
        val bool=Boolean::class.javaPrimitiveType!!
        val legacy=NativeFamilyContract.referenceSeries
        val legacyHost=NativeFamilyContract.reference.host
        val safe=reference && !audioExtras && manager.name==legacy.manager && player.name==legacyHost.iface &&
            t.bind==legacyHost.bind && t.radio==legacy.radio && t.noSurface==legacy.noSurface
        return Binding(field(manager,mg.singleton,manager,true),field(manager,mg.wrapper,player,true),field(manager,mg.model,video,true),
            NativeHostContractResolver.engineRead(loader,ref?.engine),NativeHostContractResolver.hostRead(loader,ref?.host),
            dispatch(player,t.radio,Void.TYPE,bool),dispatch(player,t.noSurface,Void.TYPE,bool),
            method(manager,"pause",Void.TYPE),method(manager,"resume",Void.TYPE),method(manager,"release",Void.TYPE),
            method(fragment,t.adapter,seriesAdapter),method(adapter,t.getter,handler),field(handler,t.current,player),
            field(video,"vid",String::class.java),field(video,"seriesId",String::class.java),field(video,"episodesId",String::class.java),
            field(manager,mg.queue,List::class.java,true),method(series,"finish",Void.TYPE),method(fragment,t.prepare,Void.TYPE),
            field(base,ctx.field,context),if(contextOwner.isInterface)dispatch(contextOwner,ctx.accessor,contextResult) else method(contextOwner,ctx.accessor,contextResult),field(bundleOwner,ctx.bundleField,Bundle::class.java),
            method(series,m.extras,Bundle::class.java),method(fragment,t.exit,if(t.exitResult=="Z")bool else Void.TYPE),method(fragment,t.canExit,bool),
            method(manager,"playNext",Void.TYPE),if(audioExtras)m.previous?.let { method(manager,it,Void.TYPE) } else null,audioExtras,safe)
    }
    fun accept(loader:ClassLoader,match:SeriesExitRoles.Match):Boolean {
        val b=runCatching { build(loader,match) }.getOrNull() ?: return false
        NativeContractRegistry.put(loader,key,b)
        return true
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
    fun resolve(loader:ClassLoader):Binding? {
        NativeContractRegistry.get(loader,key)?.takeIf { it.referenceSafe || dynamicReady(loader,it) }?.let { return it }
        if(!NativeRuntimeProfile.reference(loader))return null
        NativeContractRegistry.get(loader,fallback)?.let { return it }
        val b=runCatching {
            val profile=NativeFamilyContract.reference
            val s=NativeFamilyContract.referenceSeries
            val access=requireNotNull(NativeAdapterContract.resolve(loader))
            val manager=Class.forName(s.manager,false,loader)
            val video=Class.forName(NativeHookContract.VIDEO,false,loader)
            fun static(type:Class<*>)=manager.declaredFields.single { it.type==type && Modifier.isStatic(it.modifiers) && !it.isSynthetic }.name
            fun desc(name:String)="L"+name.replace('.','/')+";"
            val mg=SeriesExitRoles.Manager(desc(s.manager),static(manager),static(access.wrapper),static(video),s.queue,desc(access.wrapper.name))
            val ctx=SeriesExitRoles.Context("b",desc(s.context),desc(s.contextOwner),"e",desc(s.contextResult),desc(s.bundleOwner),"d")
            val t=SeriesExitRoles.Transfer(mg,access.getHandler.name,access.activeWrapper.name,profile.host.bind,s.radio,s.noSurface,s.exit,
                "V",s.canExit,s.prepare,s.adapter,ctx)
            build(loader,SeriesExitRoles.Match(t,s.extras,s.previous)).takeIf { it.referenceSafe }
        }.getOrNull() ?: return null
        return NativeContractRegistry.put(loader,fallback,b)
    }
}
