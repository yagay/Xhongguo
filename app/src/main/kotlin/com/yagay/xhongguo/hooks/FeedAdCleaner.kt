package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/** CN 74232 classes25.dex. Only the dedicated FeedDraw advertisement queue.
 * getAd already returns null when its queue is empty/expired. No changes to
 * regular feed models, playback, reward callbacks, or shared AB configuration. */
internal object FeedAdCleaner {
    private const val MANAGER = "com.dragon.read.ad.feeddraw.FeedDrawAdManager"
    private const val ITEM = "com.dragon.read.ad.feeddraw.IFeedDrawAd"
    val auditIds = listOf("adFeedRequest", "adFeedCacheTransfer", "adFeedOffer", "adFeedGet")
    fun install(module: MainHook,loader:ClassLoader,audit:HookBindingAudit,reference:Boolean,enabled:()->Boolean) {
        fun load(name: String) = Class.forName(name, false, loader)
        fun bind(id: String, owner: String, name: String, params: List<String>, result: String,
                 static: Boolean, consumeExisting: Boolean = false) {
            try {
                val method = load(owner).getDeclaredMethod(name, *params.map(::load).toTypedArray())
                require(method.returnType.name == result && Modifier.isStatic(method.modifiers) == static &&
                    !Modifier.isAbstract(method.modifiers)) { "signature mismatch" }
                method.isAccessible = true
                val bound = audit.attempt(id, method.toGenericString()) {
                    module.hook(method).setId("xh_" + id)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            if (!enabled()) return@Hooker chain.proceed()
                            if (consumeExisting) {
                                // Preserve native poll/expiry handling. Count only a
                                // non-null advertisement actually discarded, not every
                                // request for a possibly empty queue.
                                val original = chain.proceed()
                                AdRuntimeEvidence.record(id + "Observed")
                                if (original != null) AdRuntimeEvidence.record(id + "Blocked")
                                null
                            } else {
                                AdRuntimeEvidence.record(id + "Blocked")
                                null
                            }
                        })
                }
                if (bound) LogUtil.info("Feed广告清理: 已注册 $id " + method.toGenericString())
            } catch (e: Throwable) {
                LogUtil.error("Feed广告清理: 绑定失败 $id", e)
            }
        }
        if(reference) {
            bind("adFeedRequest","c23.g","b",listOf("java.lang.String"),"void",true)
            bind("adFeedCacheTransfer","c23.g","a",emptyList(),"void",true)
        }
        bind("adFeedOffer", MANAGER, "offer\$ad_impl_hongguoRelease", listOf(ITEM), "void", false)
        bind("adFeedGet", MANAGER, "getAd", emptyList(), ITEM, false, consumeExisting = true)
        LogUtil.info("Feed广告清理: 注册 " + auditIds.sumOf(audit::count) + "/" + auditIds.size)
    }
}
