package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object BottomCommercePromoCleaner {
    private val contract = BottomCommercePromoContract
    private val key = NativeContractRegistry.Key(BottomCommercePromoContract.ROUTE, Method::class.java)

    fun accept(loader: ClassLoader, match: BottomCommercePromoContract.Match): Boolean {
        val method = runCatching {
            val owner = Class.forName(match.owner, false, loader)
            val callback = Class.forName(match.callback, false, loader)
            val bubble = Class.forName(contract.BUBBLE, false, loader)
            val target = owner.getDeclaredMethod(match.method, callback, bubble)
            require(target.returnType == Boolean::class.javaPrimitiveType &&
                !Modifier.isStatic(target.modifiers) && !Modifier.isAbstract(target.modifiers) &&
                !Modifier.isNative(target.modifiers) && !target.isBridge && !target.isSynthetic)
            require(listOf("taskKey", "text", "iconUrl").all {
                val field = bubble.getDeclaredField(it)
                field.type == String::class.java && !Modifier.isStatic(field.modifiers)
            })
            target.apply { isAccessible = true }
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader, key, method)
    }

    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, enabled: () -> Boolean) {
        val method = NativeContractRegistry.get(loader, key) ?: return
        val id = contract.AUDIT_ID
        val registered = audit.attempt(id, method.toGenericString()) {
            NativeHookRegistrar.install(module, method, "xh_$id", Hooker { chain ->
                AdRuntimeEvidence.record(id+"Triggered")
                FeatureTrace.route(id, FeatureTrace.Stage.TRIGGERED, "bottom commerce admission")
                if (!enabled()) return@Hooker chain.proceed()
                // Use the native admission's declined result without scheduling or showing a popup.
                AdRuntimeEvidence.record(id+"Blocked")
                FeatureTrace.route(id, FeatureTrace.Stage.APPLIED, "popup admission declined")
                false
            })
        }
        val stage = if (registered) FeatureTrace.Stage.REGISTERED else FeatureTrace.Stage.ERROR
        FeatureTrace.route(id, stage, "bottom commerce admission")
        if (registered) LogUtil.info("底栏电商促销: 原生展示入口已注册")
    }
}
