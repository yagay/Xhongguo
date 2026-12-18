package com.yagay.xhongguo.hooks

import android.app.Application
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.SettingsKeys
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Process-start opt-in. The hotfix service must see one consistent decision
 * throughout initialization, even if the user changes preferences later. */
internal object HostHotfixPolicy {
    private const val API="com.dragon.read.base.hotfix.HotFixInitServiceApi"
    private const val IMPL="com.dragon.read.base.hotfix.ReparoHotFixInitServiceImpl"
    private const val CONFIG="com.bytedance.reparo.IReparoConfig"
    private class Binding(val entries:Map<String,Method>) {
        @Volatile var armed=false
    }
    private val key=NativeContractRegistry.Key("host.reparo.v1",Binding::class.java)
    fun enabled(values:Map<String,*>)=values["master_on"]==true && values[SettingsKeys.BLOCK_HOST_HOTFIX]==true

    fun early(module:MainHook,loader:ClassLoader,pkg:String,values:Map<String,*>) {
        if(pkg==TargetNames.CN_PACKAGE && enabled(values))
            install(loader,NativeHookRegistrar(module,HookBindingAudit()))
    }

    private fun resolve(loader:ClassLoader):Binding {
        NativeContractRegistry.get(loader,key)?.let { return it }
        val api=Class.forName(API,false,loader)
        val impl=Class.forName(IMPL,false,loader)
        val config=Class.forName(CONFIG,false,loader)
        require(api.isInterface && api.isAssignableFrom(impl) && !Modifier.isAbstract(impl.modifiers))
        fun entry(name:String,static:Boolean,vararg args:Class<*>):Method {
            val method=impl.getDeclaredMethod(name,*args)
            require(method.returnType==Void.TYPE && Modifier.isStatic(method.modifiers)==static &&
                !Modifier.isAbstract(method.modifiers) && !method.isBridge && !method.isSynthetic)
            if(!static) {
                val declaration=api.getDeclaredMethod(name,*args)
                require(Modifier.isPublic(method.modifiers) && declaration.returnType==Void.TYPE &&
                    Modifier.isAbstract(declaration.modifiers))
            }
            return method
        }
        val provider=impl.getDeclaredMethod("getReparoConfig",Application::class.java)
        require(Modifier.isStatic(provider.modifiers) && provider.returnType==config)
        val entries=linkedMapOf(
            "host-reparo-remote" to entry("loadRemotePatch",false),
            "host-reparo-local" to entry("doInit",true,Application::class.java),
            "host-reparo-init" to entry("initialize",false,Application::class.java))
        return NativeContractRegistry.put(loader,key,Binding(entries))
    }

    @Synchronized fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        val binding=runCatching { resolve(loader) }.getOrElse {
            LogUtil.warn("官方热更新 未匹配 Reparo 服务 "+it.javaClass.simpleName)
            return
        }
        if(binding.armed)return
        // Partial installation remains pass-through. A later package-ready
        // attempt can complete the same loader-scoped registration.
        val complete=binding.entries.all { (route,method)->
            registrar.exact(method,route,"xh_"+route.replace('-','_')) { chain->
                if(!binding.armed)chain.proceed() else {
                    runCatching {
                        FeatureFaultGuard.run(route) {
                            LogUtil.info("官方热更新 已拦截 $route")
                            FeatureTrace.featureBatched(SettingsKeys.BLOCK_HOST_HOTFIX,
                                FeatureTrace.Stage.APPLIED,"Reparo service call suppressed",route)
                        }
                    }
                    null
                }
            }
        }
        binding.armed=complete
        LogUtil.info("官方热更新 Reparo 启动拦截 enabled=$complete")
    }
}
