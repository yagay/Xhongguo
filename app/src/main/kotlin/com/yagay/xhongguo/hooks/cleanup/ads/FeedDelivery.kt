package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class FeedRefillBudget {
    private var attempts=0
    private var generation=0L
    private var pending=false
    @Synchronized fun reserve():Long? {
        if(pending || attempts>=3)return null
        pending=true
        return ++generation
    }
    @Synchronized fun begin(token:Long):Boolean {
        if(!pending || token!=generation)return false
        pending=false
        attempts++
        return true
    }
    @Synchronized fun reset() { generation++;pending=false;attempts=0 }
}

internal object FeedDelivery {
    @Volatile var ports:Set<String> = emptySet()
    private const val AGENCY="com.dragon.read.component.shortvideo.impl.feedtab.FeedTabDataStrategyAgency"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val states=WeakIdentityStore<Any,FeedRefillBudget>()
    private val converted=WeakIdentityStore<Any,Set<Category>>()
    private data class Route(val field:java.lang.reflect.Field,val view:Method,val sync:Method,
        val cursors:List<Method>,val load:Method,val size:Method,val finish:Method,val first:Method)
    @Volatile private var route:Route?=null

    fun rememberEmpty(output:Any?,removed:Set<Category>):Any? {
        if(output !is List<*> || output.isNotEmpty())return output
        // Never mark a shared emptyList singleton.
        return ArrayList<Any?>().also { converted[it]=removed.toSet() }
    }
    fun consume(items:List<*>):Set<Category> = converted.remove(items).orEmpty()

    private fun method(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        owner.getDeclaredMethod(name,*args).apply {
            require(returnType==result && !isSynthetic && !isBridge &&
                !Modifier.isAbstract(modifiers) && !Modifier.isStatic(modifiers))
            isAccessible=true
        }

    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                matches:List<LiveFeedRoutes.Match>,enabled:(Category)->Boolean) {
        val all=ports.map { it.split('|') }
        runCatching {
            val names=all.single { it.size==8 && it.first()=="refill" }
            val fragment=Class.forName(LiveFeedRoutes.OWNER,false,loader)
            val agency=Class.forName(AGENCY,false,loader)
            val first=LiveFeedCleaner.resolve(loader,matches.single { it.role=="liveFirstData" }) ?: error("first")
            val field=fragment.declaredFields.single { it.type==agency && !Modifier.isStatic(it.modifiers) }
            field.isAccessible=true
            val s=String::class.java
            route=Route(field,fragment.getMethod("getView"),method(agency,names[1],Void.TYPE),
                names.subList(2,5).map { method(agency,it,s) },
                method(fragment,names[5],Void.TYPE,s,s,s),method(agency,names[6],Integer.TYPE),
                method(agency,names[7],Void.TYPE,java.lang.Boolean.TYPE),first)
            LogUtil.info("信息流补载: 请求、游标、刷新完成及首屏签名已匹配")
        }.onFailure { LogUtil.warn("信息流补载未匹配 "+it.javaClass.simpleName) }

        // Intercept the feed adapter before it selects a provider or creates a holder.
        val candidates=all.filter { it.size==4 && it.first()=="adapter" }.groupBy { it[1] }
        val adapter=candidates.entries.singleOrNull { entry ->
            entry.value.map { it[2] }.containsAll(listOf("append","indexed","support"))
        } ?: return LogUtil.warn("信息流适配器缺失或不唯一")
        val owner=runCatching { Class.forName(adapter.key,false,loader) }.getOrNull() ?: return
        for((kind,entries) in adapter.value.groupBy { it[2] })runCatching {
            val name=entries.single()[3]
            val id="feedBeforeProvider"+kind
            if(audit.count(id)>0)return@runCatching
            val list=List::class.java
            val target=when(kind) {
                "append"->method(owner,name,Void.TYPE,list)
                "replace"->method(owner,name,Void.TYPE,Integer.TYPE,list)
                "indexed","support"->method(owner,name,Void.TYPE,Integer.TYPE,list,java.lang.Boolean.TYPE)
                else->return@runCatching
            }
            NativeHookRegistrar(module,audit).exact(target,id,"xh_"+id) { chain ->
                val arg=if(kind=="append")0 else 1
                val items=chain.getArg(arg) as? List<*> ?: return@exact chain.proceed()
                val active=FeedRules.promotions.filter(enabled).toSet()
                if(active.isEmpty())return@exact chain.proceed()
                val index=if(arg==1)chain.getArg(0) as? Int else null
                val result=LiveFeedPolicy.filter(items,index) {
                    runCatching { FeedRules.reason(it,active)!=null }.getOrDefault(false)
                }
                if(result.removed==0)return@exact chain.proceed()
                AdRuntimeEvidence.record(id+"Blocked")
                if(result.items.isEmpty())return@exact null
                val args=chain.args.toTypedArray()
                args[arg]=result.items
                if(index!=null && index in items.indices)args[0]=result.selectedIndex
                chain.proceed(args)
            }
        }.onFailure { LogUtil.warn("信息流适配器未绑定 "+kind+" "+it.javaClass.simpleName) }
    }

    fun delivered(host:Any?,id:String,items:List<*>):Boolean {
        if(host==null || items.isEmpty())return false
        val state=states[host] ?: return false
        state.reset()
        states.removeIfSame(host,state)
        if(id!="liveMoreData")return false
        val r=route ?: return false
        val restore=runCatching { r.size.invoke(r.field.get(host))==0 }.getOrDefault(false)
        if(!restore)return false
        r.first.invoke(host,0,items)
        AdRuntimeEvidence.record("feedFirstRecovered")
        return true
    }

    fun finishRefresh(host:Any?,callback:Any?):Boolean {
        val r=route ?: return false
        if(host==null || callback !is Function0<*>)return false
        val agency=runCatching { r.field.get(host) }.getOrNull() ?: return false
        if(runCatching { r.finish.invoke(agency,false) }.isFailure)return false
        callback.invoke()
        return true
    }

    fun empty(host:Any?,reasons:Set<Category>,enabled:(Category)->Boolean) {
        val r=route ?: return
        if(host==null || reasons.isEmpty())return
        val state=states.getOrPut(host) { FeedRefillBudget() }
        val token=state.reserve() ?: return
        val weak=WeakReference(host)
        main.postDelayed({
            val current=weak.get() ?: return@postDelayed
            if(!state.begin(token))return@postDelayed
            runCatching {
                val view=r.view.invoke(current) as? View
                if(view==null || !view.isAttachedToWindow || !view.isShown || !reasons.any(enabled)) {
                    state.reset()
                    states.removeIfSame(current,state)
                    return@runCatching
                }
                val agency=r.field.get(current) ?: return@runCatching
                r.sync.invoke(agency)
                val args=r.cursors.map { it.invoke(agency) as? String ?: return@runCatching }
                r.load.invoke(current,*args.toTypedArray())
                AdRuntimeEvidence.record("feedNativeRefillRequested")
            }.onFailure { LogUtil.warn("信息流补载失败 "+it.javaClass.simpleName) }
        },350L)
    }
}
