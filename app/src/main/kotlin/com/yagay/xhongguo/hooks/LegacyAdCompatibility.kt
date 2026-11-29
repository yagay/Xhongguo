package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Restores the ad event and presentation routes from main 34d40b2 for its
 * exact legacy profiles. Never borrow obfuscated names for unknown versions.
 * Match a unique compatible method before installing, and preserve any
 * callback-bearing request path rather than fabricating its completion.
 */
internal object LegacyAdCompatibility {
    val auditIds = listOf("adLegacyPauseEligibility", "adLegacyPauseShow",
        "adLegacyEndPresentation", "adLegacyEndEvent", "adLegacyIconEvent")

    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                names: TargetNames.Names, enabled: (Category) -> Boolean) {
        if (TargetNames.isUniversal(names)) return
        fun bind(owner: String, methodName: String, id: String,
                 match: (Method) -> Boolean, handler: (XposedInterface.Chain) -> Any?) {
            if (methodName.isBlank()) return
            try {
                val c = Class.forName(owner, false, loader)
                val matches = c.declaredMethods.filter { m ->
                    m.name == methodName && !Modifier.isAbstract(m.modifiers) &&
                        !Modifier.isStatic(m.modifiers) && match(m)
                }
                val m = matches.singleOrNull()
                if (m == null) {
                    LogUtil.info("旧版广告兼容: $id 唯一签名未匹配 count=" + matches.size)
                    return
                }
                val equivalent=when(id) {
                    "adLegacyPauseEligibility"->"adPauseEligibilityBlocked"
                    "adLegacyPauseShow"->"adPauseShowBlocked"
                    "adLegacyEndPresentation"->"adEndPresentationBlocked"
                    "adLegacyEndEvent"->"adEndEventBlocked"
                    "adLegacyIconEvent"->"adIconEventBlocked"
                    else->null
                }
                if(equivalent!=null && audit.hasEquivalent(m.toGenericString(),setOf(equivalent)))return
                if (audit.attempt(id, m.toGenericString()) {
                    module.hook(m).setId("xh_" + id)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain -> handler(chain) })
                }) LogUtil.info("旧版广告兼容: $id 已注册 " + m.toGenericString())
            } catch (e: Throwable) {
                LogUtil.warn("旧版广告兼容: $id " + e.javaClass.simpleName)
            }
        }
        val pause = "com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl"
        val end = "com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer"
        val icon = "com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer"
        val bool = Boolean::class.javaPrimitiveType!!
        // The generic native cleaner may already have matched a pause signature.
        bind(pause, "canShowPauseAd", "adLegacyPauseEligibility",
                { it.returnType == bool }) { chain ->
                if (enabled(Category.PAUSE)) {
                    AdRuntimeEvidence.record("adLegacyPauseEligibilityBlocked")
                    false
                } else chain.proceed()
            }
        // Only the actual display method, not requestAd with unknown callback semantics.
        bind(pause, "onPauseAdShow", "adLegacyPauseShow",
            { it.returnType == Void.TYPE }) { chain ->
            if (enabled(Category.PAUSE)) {
                AdRuntimeEvidence.record("adLegacyPauseShowBlocked")
                null
            } else chain.proceed()
        }
        bind(end, names.adVideoEndShowMethod, "adLegacyEndPresentation",
            { it.returnType == Void.TYPE && it.parameterCount == 0 }) { chain ->
            if (enabled(Category.END)) {
                AdRuntimeEvidence.record("adLegacyEndPresentationBlocked")
                null
            } else chain.proceed()
        }
        fun eventContract(m: Method): Boolean =
            m.returnType == bool && m.parameterCount == 1 &&
                runCatching { m.parameterTypes[0].getMethod("getType").returnType == Integer.TYPE }
                    .getOrDefault(false)
        bind(end, "handleVideoEvent", "adLegacyEndEvent", ::eventContract) { chain ->
            val blocked = enabled(Category.END) && runCatching {
                val event = chain.getArg(0) ?: return@runCatching false
                event.javaClass.getMethod("getType").invoke(event) == 102
            }.getOrDefault(false)
            if (blocked) {
                AdRuntimeEvidence.record("adLegacyEndEventBlocked")
                false
            } else chain.proceed()
        }
        bind(icon, "handleVideoEvent", "adLegacyIconEvent", ::eventContract) { chain ->
            if (enabled(Category.ICON)) {
                AdRuntimeEvidence.record("adLegacyIconEventBlocked")
                false
            } else chain.proceed()
        }
    }
}
