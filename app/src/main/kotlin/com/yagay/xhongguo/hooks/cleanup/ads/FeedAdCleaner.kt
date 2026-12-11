package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/** Suppress requests, transfers, and consumption on the dedicated FeedDraw queue. */
internal object FeedAdCleaner {
    const val MANAGER = "com.dragon.read.ad.feeddraw.FeedDrawAdManager"
    const val ITEM = "com.dragon.read.ad.feeddraw.IFeedDrawAd"
    data class Match(val owner:String,val request:String,val transfer:String,val offer:String) {
        fun encode()=listOf(owner,request,transfer,offer).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=4 || p.any { it.isBlank() || it.length>512 } || p[1]==p[2])return null
                return Match(p[0],p[1],p[2],p[3])
            }
        }
    }
    private data class Binding(val request:java.lang.reflect.Method,val transfer:java.lang.reflect.Method,
        val offer:java.lang.reflect.Method)
    private val key=NativeContractRegistry.Key("feed-ad",Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val value=runCatching {
            val owner=Class.forName(match.owner,false,loader)
            fun staticVoid(name:String,vararg args:Class<*>)=owner.getDeclaredMethod(name,*args).apply {
                require(returnType==Void.TYPE && Modifier.isStatic(modifiers) &&
                    !Modifier.isAbstract(modifiers) && !isSynthetic && !isBridge)
                isAccessible=true
            }
            val manager=Class.forName(MANAGER,false,loader)
            val item=Class.forName(ITEM,false,loader)
            require(item.isInterface)
            Binding(staticVoid(match.request,String::class.java),staticVoid(match.transfer),
                NativeMethodRole.concrete(manager,match.offer,Void.TYPE,item))
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,value)
    }
    val auditIds = listOf("adFeedRequest", "adFeedCacheTransfer", "adFeedOffer", "adFeedGet")
    private fun hook(module:MainHook,audit:HookBindingAudit,method:java.lang.reflect.Method,id:String,
        enabled:()->Boolean,consumeExisting:Boolean=false) {
        require(!Modifier.isAbstract(method.modifiers) && !method.isSynthetic && !method.isBridge)
        method.isAccessible=true
        val bound=audit.attempt(id,method.toGenericString()) {
            NativeHookRegistrar.install(module,method,"xh_"+id,Hooker { chain->
                if(!enabled())return@Hooker chain.proceed()
                if(consumeExisting) {
                    val original=chain.proceed()
                    AdRuntimeEvidence.record(id+"Observed")
                    if(original!=null)AdRuntimeEvidence.record(id+"Blocked")
                } else AdRuntimeEvidence.record(id+"Blocked")
                null
            })
        }
        if(bound)LogUtil.info("Feed广告清理: 已注册 $id "+method.toGenericString())
    }
    fun installDiscovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,key) ?: return
        hook(module,audit,binding.request,"adFeedRequest",enabled)
        hook(module,audit,binding.transfer,"adFeedCacheTransfer",enabled)
        hook(module,audit,binding.offer,"adFeedOffer",enabled)
    }
    fun install(module: MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        fun load(name: String) = Class.forName(name, false, loader)
        fun bind(id: String, owner: String, name: String, params: List<String>, result: String,
                 static: Boolean, consumeExisting: Boolean = false) {
            try {
                val method = load(owner).getDeclaredMethod(name, *params.map(::load).toTypedArray())
                require(method.returnType.name == result && Modifier.isStatic(method.modifiers) == static)
                hook(module,audit,method,id,enabled,consumeExisting)
            } catch (e: Throwable) {
                LogUtil.error("Feed广告清理: 绑定失败 $id", e)
            }
        }
        installDiscovered(module,loader,audit,enabled)
        // Request/cache DEX recognition can fail without invalidating the
        // named, typed manager ingress known from the official stable APK.
        if(audit.count("adFeedOffer")==0)runCatching {
            val method=FeedAdOfferContract.select(load(MANAGER),load(ITEM))
            if(method!=null)hook(module,audit,method,"adFeedOffer",enabled)
        }.onFailure { LogUtil.warn("Feed广告清理: 独立入队验证失败 "+it.javaClass.simpleName) }
        bind("adFeedGet", MANAGER, "getAd", emptyList(), ITEM, false, consumeExisting = true)
        LogUtil.info("Feed广告清理: 注册 " + auditIds.count { audit.count(it)>0 } + "/" + auditIds.size)
    }
}
