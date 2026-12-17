package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Modifier

/** DEX-validated native feed conversion and callback entry points. */
internal object LiveFeedCleaner {
    private const val FRAGMENT = LiveFeedRoutes.OWNER
    private const val MODEL = "com.dragon.read.feed.bookmall.subtab.model.VideoTabSingleLiveModel"
    private const val ROOM = "com.dragon.read.rpc.model.LiveRoomData"
    val auditIds = listOf("liveRawData", "liveFirstData", "liveRefreshData", "liveMoreData")
    private fun filterRoute(chain:io.github.libxposed.api.XposedInterface.Chain,id:String,listArg:Int,
        selectedArg:Int?,enabled:(Category)->Boolean,isLive:(Any?)->Boolean):Any? {
        val active=FeedRules.categories.filter(enabled).toSet()
        if(active.isEmpty())return chain.proceed()
        val items=chain.getArg(listArg) as? List<*> ?: return chain.proceed()
        val selected=selectedArg?.let { chain.getArg(it) as? Int }
        val removed=linkedSetOf<Category>()
        val result=LiveFeedPolicy.filter(items,selected) { item ->
            val reason=runCatching {
                if(Category.LIVE in active && isLive(item))Category.LIVE else FeedRules.reason(item,active)
            }.getOrNull()
            if(reason!=null)removed.add(reason)
            reason!=null
        }
        val host=chain.thisObject
        val raw=id==LiveFeedRoutes.RAW_ROUTE
        if(!raw && items.isEmpty())removed.addAll(FeedDelivery.consume(items))
        if(result.removed==0 && removed.isEmpty()) {
            if(!raw && FeedDelivery.delivered(host,id,items))return null
            return chain.proceed()
        }
        // Keep the previous all-live behavior. A blocked game may never go back to the renderer.
        if(result.items.isEmpty() && removed==setOf(Category.LIVE)) {
            AdRuntimeEvidence.record(id+"AllLivePreserved")
            return chain.proceed()
        }
        val args=chain.args.toTypedArray()
        args[listArg]=result.items
        if(selectedArg!=null && selected!=null)args[selectedArg]=when {
            selected<0 -> selected
            result.items.isEmpty() -> 0
            else -> result.selectedIndex
        }
        if(!raw && FeedDelivery.delivered(host,id,result.items))return null
        val handled=id=="liveRefreshData" && result.items.isEmpty() &&
            FeedDelivery.finishRefresh(host,chain.getArg(3))
        val nativeResult=if(handled)null else chain.proceed(args)
        if(result.items.isEmpty()) {
            if(raw)return FeedDelivery.rememberEmpty(nativeResult,removed)
            FeedDelivery.empty(host,removed,enabled)
        }
        AdRuntimeEvidence.record(id+"Filtered")
        removed.forEach { FeatureTrace.featureBatched(it.key,Stage.APPLIED,"filtered list passed to native route",id) }
        LogUtil.info("内容过滤: route=$id categories=$removed removed="+result.removed+" remaining="+result.items.size)
        return nativeResult
    }
    // Before VideoFeedTabDataTransformer builds a playable single-column card.
    private fun installRaw(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                           match: LiveFeedRoutes.Match, enabled: (Category) -> Boolean) {
        try {
            val raw = Class.forName("com.dragon.read.feed.bookmall.subtab.model.VideoLiveModel", false, loader)
            require(raw.getDeclaredField("roomData").type.name == ROOM)
            val method = requireNotNull(resolveRaw(loader,match))
            if (NativeHookRegistrar(module,audit).exact(method,"liveRawData","xh_liveRawData") { chain ->
                filterRoute(chain,"liveRawData",0,null,enabled,raw::isInstance)
            }) LogUtil.info("直播清理: 已注册 liveRawData")
        } catch (e: Throwable) {
            LogUtil.warn("直播清理: 转换入口未绑定 " + e.javaClass.simpleName)
        }
    }

    fun resolveRaw(loader:ClassLoader,match:LiveFeedRoutes.Match):java.lang.reflect.Method?=runCatching {
        require(match.role==LiveFeedRoutes.RAW_ROUTE && match.owner.startsWith(LiveFeedRoutes.RAW_OWNER_PREFIX))
        Class.forName(match.owner,false,loader).declaredMethods.single {
            it.name==match.method && Modifier.isStatic(it.modifiers) && it.returnType==List::class.java &&
                it.parameterTypes.toList()==listOf(List::class.java) && !it.isSynthetic && !it.isBridge
        }.apply { isAccessible=true }
    }.getOrNull()
    fun resolve(loader:ClassLoader,match:LiveFeedRoutes.Match):java.lang.reflect.Method?=runCatching {
        val role=LiveFeedRoutes.roles.single { it.id==match.role }
        val fragment=Class.forName(FRAGMENT,false,loader)
        fragment.declaredMethods.single { m->
            m.name==match.method && m.returnType==Void.TYPE && !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic &&
                m.parameterTypes.map(LiveFeedRoutes::descriptor)==role.descriptors
        }.apply { isAccessible=true }
    }.getOrNull()
    // The native fragment also accepts an initial window and a preloaded tail in one call.
    private fun installGameWindow(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:(Category)->Boolean) {
        val id="directGameWindow"
        if(audit.count(id)>0)return
        runCatching {
            val fragment=Class.forName(FRAGMENT,false,loader)
            val signature=listOf(Integer.TYPE,java.lang.Boolean.TYPE,List::class.java,List::class.java)
            val method=fragment.declaredMethods.single {
                it.returnType==Void.TYPE && it.parameterTypes.toList()==signature &&
                    !it.isSynthetic && !it.isBridge && !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers)
            }
            NativeHookRegistrar(module,audit).exact(method,id,"xh_"+id) { chain ->
                val active=FeedRules.promotions.filter(enabled).toSet()
                if(active.isEmpty())return@exact chain.proceed()
                val head=chain.getArg(2) as? List<*> ?: return@exact chain.proceed()
                val tail=chain.getArg(3) as? List<*> ?: return@exact chain.proceed()
                val index=chain.getArg(0) as? Int ?: return@exact chain.proceed()
                val removed=linkedSetOf<Category>()
                val batch=LiveFeedPolicy.withoutGames(head,tail,index) {
                    val reason=runCatching { FeedRules.reason(it,active) }.getOrNull()
                    if(reason!=null)removed.add(reason)
                    reason!=null
                }
                if(head.isEmpty())removed.addAll(FeedDelivery.consume(head))
                if(tail.isEmpty())removed.addAll(FeedDelivery.consume(tail))
                if(batch.head.isNotEmpty() || batch.tail.isNotEmpty())
                    FeedDelivery.delivered(chain.thisObject,id,batch.head.ifEmpty { batch.tail })
                if(batch.removed==0 && removed.isEmpty())return@exact chain.proceed()
                val args=chain.args.toTypedArray()
                args[0]=batch.position
                args[2]=batch.head
                args[3]=batch.tail
                val result=chain.proceed(args)
                if(batch.head.isEmpty() && batch.tail.isEmpty())FeedDelivery.empty(chain.thisObject,removed,enabled)
                removed.forEach { AdRuntimeEvidence.record(id+it.name+"Filtered") }
                removed.forEach { FeatureTrace.featureBatched(it.key,Stage.APPLIED,"blocked before feed window dispatch",id) }
                result
            }
        }.onFailure { LogUtil.warn("直玩游戏列表未绑定: "+it.javaClass.simpleName) }
    }

    fun installResolved(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                        matches:List<LiveFeedRoutes.Match>,enabled:(Category)->Boolean) {
        FeedDelivery.install(module,loader,audit,matches,enabled)
        installGameWindow(module,loader,audit,enabled)
        matches.filter { it.role==LiveFeedRoutes.RAW_ROUTE }.distinct().singleOrNull()?.let {
            installRaw(module,loader,audit,it,enabled)
        }
        val callbacks=LiveFeedRoutes.unique(matches)
        if(callbacks.isEmpty())return
        try {
            fun load(name: String) = Class.forName(name, false, loader)
            val model = load(MODEL)
            require(model.getDeclaredField("roomData").type.name==ROOM &&
                model.getMethod("getVideoData").let { it.parameterCount==0 && it.returnType.name==NativeHookContract.VIDEO })
            fun bind(match:LiveFeedRoutes.Match) {
                val role=LiveFeedRoutes.roles.single { it.id==match.role }
                val id=role.id;val listArg=role.listArg;val selectedArg=role.selectedArg
                try {
                    val method=resolve(loader,match) ?: error("live route signature")
                    if(audit.hasEquivalent(method.toGenericString(),setOf(id)))return
                    if(NativeHookRegistrar(module,audit).exact(method,id,"xh_"+id) { chain->
                        filterRoute(chain,id,listArg,selectedArg,enabled,model::isInstance)
                    }) LogUtil.info("直播清理: 已注册 $id")
                } catch (e: Throwable) {
                    LogUtil.warn("直播清理: $id 未绑定 " + e.javaClass.simpleName)
                }
            }
            callbacks.forEach(::bind)
        } catch (e: Throwable) {
            LogUtil.warn("直播清理: 模型或入口未匹配 " + e.javaClass.simpleName)
        }
        LogUtil.info("直播清理: 注册 " + auditIds.sumOf(audit::count) + "/" + auditIds.size)
    }
}
