package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Use the native ad-disabled decision within its own synchronous request. */
internal object PauseAdRequestContract {
    const val OWNER="com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl"
    data class Match(val scene:String,val callback:String,val gateOwner:String,val gate:String) {
        fun encode()=listOf(scene,callback,gateOwner,gate).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=4 || p.any { it.isBlank() || it.length>512 })return null
                return Match(p[0],p[1],p[2],p[3])
            }
        }
    }

    private data class Binding(val request:Method,val gate:Method)
    private class RequestScope(var gateReached:Boolean=false)
    private val key=NativeContractRegistry.Key("pause-ad-request",Binding::class.java)
    private val active=ThreadLocal<RequestScope>()
    private val installed=WeakIdentityStore<ClassLoader,Binding>()
    fun scopedReady(loader:ClassLoader)=installed[loader]!=null

    fun accept(loader:ClassLoader,match:Match):Boolean {
        val bound=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER)
            val scene=load(match.scene)
            val callback=load(match.callback)
            require(!scene.isPrimitive && callback.isInterface)
            NativeMethodRole.concrete(owner,"canShowPauseAd",java.lang.Boolean.TYPE,scene)
            val request=NativeMethodRole.concrete(owner,"requestAd",Void.TYPE,scene,callback)
            val gate=load(match.gateOwner).getDeclaredMethod(match.gate).apply {
                require(returnType==java.lang.Boolean.TYPE && Modifier.isStatic(modifiers) &&
                    !Modifier.isAbstract(modifiers) && !isSynthetic && !isBridge)
                isAccessible=true
            }
            Binding(request,gate)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,bound)
    }

    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val b=NativeContractRegistry.get(loader,key) ?: return
        val gate=audit.attempt("adPauseRequestScopedGate",b.gate.toGenericString()) {
            NativeHookRegistrar.install(module,b.gate,"xh_pause_ad_request_gate",Hooker { chain->
                val scope=active.get()
                if(installed[loader] != b || scope==null || scope.gateReached)return@Hooker chain.proceed()
                scope.gateReached=true
                val official=chain.proceed()
                if(official!=true || !enabled())return@Hooker official
                AdRuntimeEvidence.record("adPauseRequestGateBlocked")
                false
            })
        }
        if(!gate)return
        val request=audit.attempt("adPauseRequestScope",b.request.toGenericString()) {
            NativeHookRegistrar.install(module,b.request,"xh_pause_ad_request_scope",Hooker { chain->
                val before=active.get()
                active.set(RequestScope())
                try { chain.proceed() }
                finally { if(before==null)active.remove() else active.set(before) }
            })
        }
        if(request)installed[loader]=b
    }
}
