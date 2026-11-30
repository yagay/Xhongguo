package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/** DEX-validated native feed conversion and callback entry points. */
internal object LiveFeedCleaner {
    private const val FRAGMENT = LiveFeedRoutes.OWNER
    private const val MODEL = "com.dragon.read.feed.bookmall.subtab.model.VideoTabSingleLiveModel"
    private const val ROOM = "com.dragon.read.rpc.model.LiveRoomData"
    val auditIds = listOf("liveRawData", "liveFirstData", "liveRefreshData", "liveMoreData")
    // Before VideoFeedTabDataTransformer builds a playable single-column card.
    private fun installRaw(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                           match: LiveFeedRoutes.Match, enabled: () -> Boolean) {
        try {
            val raw = Class.forName("com.dragon.read.feed.bookmall.subtab.model.VideoLiveModel", false, loader)
            require(raw.getDeclaredField("roomData").type.name == ROOM)
            val method = requireNotNull(resolveRaw(loader,match))
            if (NativeHookRegistrar(module,audit).exact(method,"liveRawData","xh_liveRawData") { chain ->
                        if (!enabled()) return@exact chain.proceed()
                        val items = chain.getArg(0) as? List<*> ?: return@exact chain.proceed()
                        val result = LiveFeedPolicy.filter(items, null) { raw.isInstance(it) }
                        if (result.removed == 0) return@exact chain.proceed()
                        // The transformer iterates its input and builds a new list;
                        // empty input is valid locally, but native pagination has
                        // not been verified with an exclusively live page.
                        if (result.items.isEmpty()) {
                            AdRuntimeEvidence.record("liveRawDataAllLivePreserved")
                            return@exact chain.proceed()
                        }
                        val args = chain.args.toTypedArray()
                        args[0] = result.items
                        val converted = chain.proceed(args)
                        AdRuntimeEvidence.record("liveRawDataFiltered")
                        FeatureTrace.featureBatched(Category.LIVE.key,Stage.APPLIED,"filtered mixed list passed to native converter","liveRawData")
                        LogUtil.info("直播清理: 转换前过滤 removed=" + result.removed + " remaining=" + result.items.size)
                        converted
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
    fun installResolved(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                        matches:List<LiveFeedRoutes.Match>,enabled:()->Boolean) {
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
                    if (audit.attempt(id, method.toGenericString()) {
                        NativeHookRegistrar.install(module,method,"xh_" + id,Hooker { chain ->
                                if (!enabled()) return@Hooker chain.proceed()
                                val items = chain.getArg(listArg) as? List<*> ?: return@Hooker chain.proceed()
                                val selected = selectedArg?.let { chain.getArg(it) as? Int }
                                val result = LiveFeedPolicy.filter(items, selected) { model.isInstance(it) }
                                if (result.removed == 0) return@Hooker chain.proceed()
                                // A page consisting exclusively of live rooms may have
                                // no normal fallback. Preserve the original page rather
                                // than clear it or strand native refresh/append state.
                                if (result.items.isEmpty()) {
                                    AdRuntimeEvidence.record(id + "AllLivePreserved")
                                    return@Hooker chain.proceed()
                                }
                                val args = chain.args.toTypedArray()
                                args[listArg] = result.items
                                if (selectedArg != null && selected != null)
                                    args[selectedArg] = result.selectedIndex
                                val updated = chain.proceed(args)
                                AdRuntimeEvidence.record(id + "Filtered")
                                FeatureTrace.featureBatched(Category.LIVE.key,Stage.APPLIED,"filtered mixed list passed to native callback",id)
                                LogUtil.info("直播清理: route=$id removed=" + result.removed + " remaining=" + result.items.size)
                                updated
                            })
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
