package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/** CN 7.4.2.32: classes4.dex feed callbacks and classes5.dex exact single-live model. */
internal object LiveFeedCleaner {
    private const val FRAGMENT = "com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl"
    private const val MODEL = "com.dragon.read.feed.bookmall.subtab.model.VideoTabSingleLiveModel"
    private const val DATA = "com.dragon.read.component.shortvideo.data.saas.video.d"
    private const val ROOM = "com.dragon.read.rpc.model.LiveRoomData"
    val auditIds = listOf("liveRawData", "liveFirstData", "liveRefreshData", "liveMoreData")
    // Before VideoFeedTabDataTransformer builds a playable single-column card.
    private fun installRaw(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, enabled: () -> Boolean) {
        try {
            val raw = Class.forName("com.dragon.read.feed.bookmall.subtab.model.VideoLiveModel", false, loader)
            require(raw.getDeclaredField("roomData").type.name == ROOM)
            val owner = Class.forName("com.dragon.read.component.biz.impl.bookmall.utils.b", false, loader)
            val method = owner.getDeclaredMethod("b", List::class.java)
            require(Modifier.isStatic(method.modifiers) && method.returnType == List::class.java)
            if (audit.attempt("liveRawData", method.toGenericString()) {
                module.hook(method).setId("xh_liveRawData")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (!enabled()) return@Hooker chain.proceed()
                        val items = chain.getArg(0) as? List<*> ?: return@Hooker chain.proceed()
                        val result = LiveFeedPolicy.filter(items, null) { raw.isInstance(it) }
                        if (result.removed == 0) return@Hooker chain.proceed()
                        // The transformer iterates its input and builds a new list;
                        // empty input is valid locally, but native pagination has
                        // not been verified with an exclusively live page.
                        if (result.items.isEmpty()) {
                            AdRuntimeEvidence.record("liveRawDataAllLivePreserved")
                            return@Hooker chain.proceed()
                        }
                        val args = chain.args.toTypedArray()
                        args[0] = result.items
                        AdRuntimeEvidence.record("liveRawDataFiltered")
                        LogUtil.info("直播清理: 转换前过滤 removed=" + result.removed + " remaining=" + result.items.size)
                        chain.proceed(args)
                    })
            }) LogUtil.info("直播清理: 已注册 liveRawData")
        } catch (e: Throwable) {
            LogUtil.warn("直播清理: 转换入口未绑定 " + e.javaClass.simpleName)
        }
    }
    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, enabled: () -> Boolean) {
        installRaw(module, loader, audit, enabled)
        try {
            fun load(name: String) = Class.forName(name, false, loader)
            val fragment = load(FRAGMENT)
            val model = load(MODEL)
            require(load(DATA).isAssignableFrom(model) && model.getDeclaredField("roomData").type.name == ROOM)
            fun bind(id: String, name: String, listArg: Int, selectedArg: Int?, vararg parameters: Class<*>) {
                try {
                    val method = fragment.getDeclaredMethod(name, *parameters)
                    require(method.returnType == Void.TYPE && !Modifier.isStatic(method.modifiers) &&
                        !Modifier.isAbstract(method.modifiers))
                    if (audit.attempt(id, method.toGenericString()) {
                        module.hook(method).setId("xh_" + id)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(Hooker { chain ->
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
                                AdRuntimeEvidence.record(id + "Filtered")
                                LogUtil.info("直播清理: route=$id removed=" + result.removed + " remaining=" + result.items.size)
                                chain.proceed(args)
                            })
                    }) LogUtil.info("直播清理: 已注册 $id")
                } catch (e: Throwable) {
                    LogUtil.warn("直播清理: $id 未绑定 " + e.javaClass.simpleName)
                }
            }
            bind("liveFirstData", "wh", 1, 0, java.lang.Integer::class.java, List::class.java)
            bind("liveMoreData", "th", 0, null, List::class.java)
            bind("liveRefreshData", "uh", 0, null, List::class.java,
                load("com.dragon.read.component.shortvideo.data.saas.rpcmodel.SaasClientReqType"),
                Integer.TYPE, load("kotlin.jvm.functions.Function0"))
        } catch (e: Throwable) {
            LogUtil.warn("直播清理: 模型或入口未匹配 " + e.javaClass.simpleName)
        }
        LogUtil.info("直播清理: 注册 " + auditIds.sumOf(audit::count) + "/" + auditIds.size)
    }
}
