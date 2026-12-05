package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The download configuration model is selected by its serialized field roles,
 * not by an old obfuscated class name. The actual native factory handles both
 * AB/KMP sources. Return an independent model and leave the native cache intact. */
internal object NativeDownloadConfig {
    const val ROUTE="download-config-model"
    const val CONFIG_KEY="video_download_limit_expansion_v711"
    val elements=listOf("one_day_max_episode_limit","one_day_max_series_limit","total_max_series_limit")
    data class Match(val factoryOwner:String,val factory:String,val model:String,val fields:List<String>) {
        fun encode()=(listOf(factoryOwner,factory,model)+fields).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=6 || p.any { it.isBlank() || it.length>512 } || p.drop(3).distinct().size!=3)return null
                return Match(p[0],p[1],p[2],p.drop(3))
            }
        }
    }
    data class Binding(val factory:Method,val model:Class<*>,val constructor:Constructor<*>,val fields:List<Field>)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val b=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(match.factoryOwner);val model=load(match.model)
            val factory=owner.getDeclaredMethod(match.factory).apply {
                require(Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers) && returnType==model && !isBridge)
                isAccessible=true
            }
            val instance=model.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            require(instance.size==3 && match.fields.distinct().size==3)
            val fields=match.fields.map { name->instance.single { it.name==name && it.type==Integer.TYPE }.apply { isAccessible=true } }
            val ctor=model.getDeclaredConstructor(Integer.TYPE,Integer.TYPE,Integer.TYPE,Integer.TYPE).apply { isAccessible=true }
            Binding(factory,model,ctor,fields)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,b)
    }
    data class Limits(val episode:Int,val series:Int,val total:Int) {
        fun json()="{\"one_day_max_episode_limit\":$episode,\"one_day_max_series_limit\":$series,\"total_max_series_limit\":$total}"
        fun values()=listOf(episode,series,total)
    }
    fun installAb(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,limits:()->Limits?) {
        val registrar=NativeHookRegistrar(module,audit)
        try {
            val owner=Class.forName("com.dragon.read.base.ssconfig.SsConfigMgr",false,loader)
            val str=String::class.java
            val signatures=listOf(listOf(str,str),listOf(str,str,Boolean::class.javaPrimitiveType!!,Boolean::class.javaPrimitiveType!!),
                listOf(str,str,Boolean::class.javaPrimitiveType!!,Boolean::class.javaPrimitiveType!!,Class::class.java))
            signatures.forEachIndexed { index,params ->
                val m=runCatching { owner.getDeclaredMethod("getABValueJson",*params.toTypedArray()) }.getOrNull() ?: return@forEachIndexed
                if(m.returnType!=str || !Modifier.isStatic(m.modifiers) || m.isBridge)return@forEachIndexed
                registrar.exact(m,"downloadLimitAB","xh_download_ab_$index") { chain ->
                    val replacement=if(chain.getArg(0)==CONFIG_KEY)limits()?.json() else null
                    if(replacement!=null) { LogUtil.incr("downloadLimitABOverride");replacement } else chain.proceed()
                }
            }
        }catch(error:Exception) { FeatureTrace.route("downloadLimitAB",FeatureTrace.Stage.MISSING,error.javaClass.simpleName) }
    }
    fun installDiscovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,limits:()->Limits?):Boolean {
        val binding=NativeContractRegistry.get(loader,key) ?: return false
        return NativeHookRegistrar(module,audit).exact(binding.factory,ROUTE,"xh_download_config_factory") { chain ->
            val original=chain.proceed()
            val selected=limits()
            if(selected==null || original?.javaClass!=binding.model)original else {
                val replacement=FeatureFaultGuard.prepare(ROUTE) {
                    // The audited serializer constructor's first argument is the
                    // three-element presence mask. Read back all roles before use.
                    val value=binding.constructor.newInstance(7,selected.episode,selected.series,selected.total)
                    value.takeIf { v->binding.fields.map { it.getInt(v) }==selected.values() }
                }
                if(replacement!=null) {
                    LogUtil.incr("downloadLimitObjectOverride")
                    FeatureTrace.featureBatched("download_limit_unlimit",FeatureTrace.Stage.APPLIED,"native config factory",ROUTE)
                }
                replacement ?: original
            }
        }
    }
}
