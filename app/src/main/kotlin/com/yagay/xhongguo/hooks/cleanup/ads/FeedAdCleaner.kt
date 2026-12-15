package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.hooks.FeedAdEvidenceStage.*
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
    private val evidence=java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicLong>()
    private var discoverySummary:String?=null
    @Synchronized fun reportDiscovery(outcome:String,candidates:Int?,cached:Boolean) {
        val message="DEX source="+(if(cached)"CACHE" else "SCAN")+" status="+outcome+
            " candidates="+(candidates?.toString() ?: "not-rescanned")
        if(discoverySummary==message)return
        discoverySummary=message
        LogUtil.info("刷剧广告证据: "+message)
        FeatureTrace.route("feed-ad-dex-evidence",FeatureTrace.Stage.OBSERVED,message)
    }
    private fun stage(id:String,result:FeedAdEvidenceStage,source:String="runtime") {
        val token=id+":"+result.name+":"+source
        val n=evidence.computeIfAbsent(token) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet()
        // Bootstrap retries and hot callbacks must not flood a diagnostic export.
        val lifecycle=when(result) {
            MATCHED,REGISTERED,REGISTRATION_FAILED,WAITING_DISCOVERY,NO_MATCH->true
            else->false
        }
        if(n==1L || !lifecycle && (n and (n-1L))==0L) {
            val detail="route=$id stage="+result.name+" source=$source count=$n"
            LogUtil.info("刷剧广告证据: "+detail)
            // Keep this separate from the feature verdict. One route is not all four.
            FeatureTrace.route("feed-ad-evidence:"+id,FeatureTrace.Stage.OBSERVED,detail)
        }
    }
    val auditIds = listOf("adFeedRequest", "adFeedCacheTransfer", "adFeedOffer", "adFeedGet")
    private fun hook(module:MainHook,audit:HookBindingAudit,method:java.lang.reflect.Method,id:String,
        enabled:()->Boolean,consumeExisting:Boolean=false,source:String) {
        require(!Modifier.isAbstract(method.modifiers) && !method.isSynthetic && !method.isBridge)
        method.isAccessible=true
        stage(id,MATCHED,source)
        val bound=audit.attempt(id,method.toGenericString()) {
            NativeHookRegistrar.install(module,method,"xh_"+id,Hooker { chain->
                stage(id,TRIGGERED,source)
                if(!enabled()) {
                    stage(id,FeedAdEvidenceStage.decision(false,consumeExisting,false),source)
                    return@Hooker chain.proceed()
                }
                if(consumeExisting) {
                    val original=chain.proceed()
                    stage(id,FeedAdEvidenceStage.decision(true,true,original!=null),source)
                    AdRuntimeEvidence.record(id+"Observed")
                    if(original!=null)AdRuntimeEvidence.record(id+"Blocked")
                } else {
                    stage(id,FeedAdEvidenceStage.decision(true,false,false),source)
                    AdRuntimeEvidence.record(id+"Blocked")
                }
                null
            })
        }
        stage(id,if(bound)REGISTERED else REGISTRATION_FAILED,source)
    }
    fun installDiscovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,key)
        if(binding==null) {
            stage("adFeedRequest",WAITING_DISCOVERY,"DEX")
            stage("adFeedCacheTransfer",WAITING_DISCOVERY,"DEX")
            return
        }
        hook(module,audit,binding.request,"adFeedRequest",enabled,source="DEX")
        hook(module,audit,binding.transfer,"adFeedCacheTransfer",enabled,source="DEX")
        hook(module,audit,binding.offer,"adFeedOffer",enabled,source="DEX")
    }
    /** Conservative fallback for legacy Gclean resource anchors.
     * Tracks only changes made by this module and restores them on view recycling. */
    private data class HiddenView(val visibility: Int, val height: Int, val params: android.view.ViewGroup.LayoutParams)
    private val hiddenViews = java.util.WeakHashMap<android.view.View, HiddenView>()
    private val resolvedIds = java.util.WeakHashMap<android.content.res.Resources, Pair<Int, Int>>()
    private fun installViewFallback(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                                    enabled: () -> Boolean) {
        try {
            val owner = Class.forName("androidx.recyclerview.widget.RecyclerView", false, loader)
            val method = owner.getDeclaredMethod("dispatchChildAttached", android.view.View::class.java)
            stage("adFeedViewFallback", MATCHED, "VIEW")
            val bound = audit.attempt("adFeedViewFallback", method.toGenericString()) {
                NativeHookRegistrar.install(module, method, "xh_ad_feed_view_fallback", Hooker { chain ->
                    stage("adFeedViewFallback", TRIGGERED, "VIEW")
                    try {
                        val recycler = chain.thisObject as? android.view.View
                        val child = chain.getArg(0) as? android.view.View
                        if (recycler != null && child != null) {
                            val res = recycler.resources
                            val ids = synchronized(resolvedIds) {
                                resolvedIds[res] ?: Pair(
                                    res.getIdentifier("hap", "id", recycler.context.packageName),
                                    res.getIdentifier("fzp", "id", recycler.context.packageName)
                                ).also { resolvedIds[res] = it }
                            }
                            fun containsAd(view: android.view.View, depth: Int): Boolean {
                                if (view.id == ids.second) return true
                                if (depth <= 0 || view !is android.view.ViewGroup) return false
                                for (i in 0 until view.childCount) {
                                    if (containsAd(view.getChildAt(i), depth - 1)) return true
                                }
                                return false
                            }
                            val anchorsVerified = ids.first != 0 && ids.second != 0 &&
                                runCatching { res.getResourceTypeName(ids.first)=="id" &&
                                    res.getResourceTypeName(ids.second)=="id" &&
                                    res.getResourcePackageName(ids.first)==recycler.context.packageName &&
                                    res.getResourcePackageName(ids.second)==recycler.context.packageName }.getOrDefault(false)
                            // A resource anchor alone is not proof of an ad: require a second,
                            // independent semantic signal from the bound ViewHolder type.
                            val holder = runCatching {
                                recycler.javaClass.methods.firstOrNull {
                                    it.name == "getChildViewHolder" && it.parameterCount == 1 &&
                                        it.parameterTypes[0] == android.view.View::class.java
                                }?.invoke(recycler, child)
                            }.getOrNull()
                            val holderName = holder?.javaClass?.name?.lowercase(java.util.Locale.ROOT).orEmpty()
                            val adHolder = holderName.contains("adviewholder") ||
                                holderName.contains("advert") || holderName.contains("feeddrawad")
                            val shouldHide = enabled() && anchorsVerified && adHolder &&
                                recycler.id == ids.first && containsAd(child, 6)
                            val prior = synchronized(hiddenViews) { hiddenViews[child] }
                            if (shouldHide) {
                                if (prior == null) {
                                    val lp = child.layoutParams
                                    if (lp != null) {
                                        synchronized(hiddenViews) {
                                            hiddenViews[child] = HiddenView(child.visibility, lp.height, lp)
                                        }
                                    }
                                }
                                if(child.visibility != android.view.View.GONE || child.layoutParams?.height != 0) {
                                    child.visibility = android.view.View.GONE
                                    child.layoutParams?.height = 0
                                    child.requestLayout()
                                }
                                stage("adFeedViewFallback", BLOCKED_CALL, "VIEW_CONFIRMED_HOLDER")
                                AdRuntimeEvidence.record("adFeedViewFallback")
                            } else if (prior != null) {
                                if (child.visibility == android.view.View.GONE)
                                    child.visibility = prior.visibility
                                if (child.layoutParams === prior.params && child.layoutParams?.height == 0)
                                    child.layoutParams?.height = prior.height
                                child.requestLayout()
                                synchronized(hiddenViews) { hiddenViews.remove(child) }
                            }
                        }
                    } catch (e: Throwable) {
                        LogUtil.warn("Feed广告布局兜底: " + e.javaClass.simpleName)
                    }
                    chain.proceed()
                })
            }
            stage("adFeedViewFallback", if (bound) REGISTERED else REGISTRATION_FAILED, "VIEW")
        } catch (e: Throwable) {
            LogUtil.warn("Feed广告布局兜底未绑定: " + e.javaClass.simpleName)
        }
    }
    fun install(module: MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        installViewFallback(module,loader,audit,enabled)
        fun load(name: String) = Class.forName(name, false, loader)
        fun bind(id: String, owner: String, name: String, params: List<String>, result: String,
                 static: Boolean, consumeExisting: Boolean = false) {
            try {
                val method = load(owner).getDeclaredMethod(name, *params.map(::load).toTypedArray())
                require(method.returnType.name == result && Modifier.isStatic(method.modifiers) == static)
                hook(module,audit,method,id,enabled,consumeExisting,source="TYPED")
            } catch (e: Throwable) {
                stage(id,NO_MATCH,"TYPED")
                LogUtil.warn("Feed广告清理: 结构校验失败 $id "+e.javaClass.simpleName)
            }
        }
        installDiscovered(module,loader,audit,enabled)
        // Request/cache DEX recognition can fail without invalidating the
        // named, typed manager ingress known from the official stable APK.
        if(audit.count("adFeedOffer")==0)runCatching {
            val method=FeedAdOfferContract.select(load(MANAGER),load(ITEM))
            if(method!=null)hook(module,audit,method,"adFeedOffer",enabled,source="TYPED")
            else stage("adFeedOffer",NO_MATCH,"TYPED")
        }.onFailure {
            stage("adFeedOffer",NO_MATCH,"TYPED")
            LogUtil.warn("Feed广告清理: 独立入队验证失败 "+it.javaClass.simpleName)
        }
        bind("adFeedGet", MANAGER, "getAd", emptyList(), ITEM, false, consumeExisting = true)
        LogUtil.info("Feed广告清理: 注册 " + auditIds.count { audit.count(it)>0 } + "/" + auditIds.size)
    }
}
