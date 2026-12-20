package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object BottomCommercePromoCleaner {
    private data class Binding(val method: Method, val taskKey: Field?)
    private val contract = BottomCommercePromoContract
    private val commonKey = NativeContractRegistry.Key(BottomCommercePromoContract.ROUTE, Binding::class.java)
    private val couponKey = NativeContractRegistry.Key(BottomCommercePromoContract.COUPON_ROUTE, Binding::class.java)

    private val nativeRenderKey = NativeContractRegistry.Key(contract.NATIVE_RENDER_ROUTE,Binding::class.java)
    private val kmpRenderKey = NativeContractRegistry.Key(contract.KMP_RENDER_ROUTE,Binding::class.java)
    private fun renderKey(kmp:Boolean)=if(kmp)kmpRenderKey else nativeRenderKey
    fun presentationReady(loader:ClassLoader,kmp:Boolean)=NativeContractRegistry.get(loader,renderKey(kmp))!=null
    fun presentationId(kmp:Boolean)=if(kmp)"adBottomCommercePromoKmpRender" else "adBottomCommercePromoNativeRender"

    fun acceptPresentation(loader:ClassLoader,match:BottomCommercePromoContract.Match,kmp:Boolean):Boolean {
        val binding=runCatching {
            if(kmp)require(match.owner==contract.KMP_VIEW_MODEL)
            val owner=Class.forName(match.owner,false,loader)
            val carrier=Class.forName(match.callback,false,loader)
            val prefix=arrayOf<Class<*>>(String::class.java,Int::class.javaPrimitiveType!!,String::class.java)
            val bubble=if(kmp)null else Class.forName(contract.BUBBLE,false,loader)
            val args=if(bubble==null)prefix+carrier else prefix+arrayOf<Class<*>>(bubble,carrier)
            val target=owner.getDeclaredMethod(match.method,*args)
            require(target.returnType==Void.TYPE && !Modifier.isStatic(target.modifiers) &&
                !Modifier.isAbstract(target.modifiers) && !Modifier.isNative(target.modifiers) &&
                !target.isBridge && !target.isSynthetic)
            val field=bubble?.getDeclaredField("taskKey")?.apply {
                require(type==String::class.java && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            target.isAccessible=true
            Binding(target,field)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,renderKey(kmp),binding)
    }

    fun installPresentation(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,kmp:Boolean,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,renderKey(kmp)) ?: return
        val id=presentationId(kmp)
        val route=renderKey(kmp).id
        val registered=audit.attempt(id,binding.method.toGenericString()) {
            NativeHookRegistrar.install(module,binding.method,"xh_$id",Hooker { chain ->
                val matches=FeatureFaultGuard.prepare(route) {
                    val model=chain.getArg(3)
                    val modelKey=binding.taskKey?.let { if(model!=null)it.get(model) as? String else null }
                    contract.blocksPresentation(true,chain.getArg(2) as? String,modelKey,
                        model!=null || !(chain.getArg(0) as? String).isNullOrEmpty())
                }==true
                if(!matches)return@Hooker chain.proceed()
                FeatureTrace.featureBatched(contract.FEATURE_KEY,FeatureTrace.Stage.TRIGGERED,"coupon presentation",id)
                if(FeatureFaultGuard.prepare(route) { enabled() }!=true)return@Hooker chain.proceed()
                FeatureTrace.featureBatched(contract.FEATURE_KEY,FeatureTrace.Stage.APPLIED,"coupon presentation prevented before binding",id)
                null
            })
        }
        FeatureTrace.feature(contract.FEATURE_KEY,if(registered)FeatureTrace.Stage.REGISTERED else FeatureTrace.Stage.ERROR,
            binding.method.toGenericString(),id)
        if(registered)LogUtil.info("底栏消费券展示前拦截入口已注册: "+id)
    }

    fun hasCouponRoute(loader: ClassLoader) = NativeContractRegistry.get(loader,couponKey) != null

    fun accept(loader: ClassLoader, match: BottomCommercePromoContract.Match, couponOnly: Boolean = false): Boolean {
        val binding = runCatching {
            val owner = Class.forName(match.owner, false, loader)
            val carrier = Class.forName(match.callback, false, loader)
            val bubble = Class.forName(contract.BUBBLE, false, loader)
            val target = if (couponOnly) owner.getDeclaredMethod(match.method, Activity::class.java, carrier, bubble)
                else owner.getDeclaredMethod(match.method, carrier, bubble)
            require(target.returnType == Boolean::class.javaPrimitiveType &&
                !Modifier.isStatic(target.modifiers) && !Modifier.isAbstract(target.modifiers) &&
                !Modifier.isNative(target.modifiers) && !target.isBridge && !target.isSynthetic)
            val fields=listOf("taskKey", "text", "iconUrl").map {
                bubble.getDeclaredField(it).apply {
                    require(type == String::class.java && !Modifier.isStatic(modifiers))
                }
            }
            if(couponOnly)require(bubble.getDeclaredField("displayStyle").let {
                it.type==Int::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers)
            })
            target.isAccessible=true
            Binding(target,if(couponOnly)fields[0].apply { isAccessible=true } else null)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader, if(couponOnly)couponKey else commonKey, binding)
    }

    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, couponOnly: Boolean = false,
                enabled: () -> Boolean) {
        val binding = NativeContractRegistry.get(loader, if (couponOnly) couponKey else commonKey) ?: return
        val id = if (couponOnly) contract.COUPON_AUDIT_ID else contract.AUDIT_ID
        val detail = if (couponOnly) "dedicated coupon admission" else "bottom commerce admission"
        val registered = audit.attempt(id, binding.method.toGenericString()) {
            NativeHookRegistrar.install(module, binding.method, "xh_$id", Hooker { chain ->
                val task = binding.taskKey?.let { field ->
                    runCatching { field.get(chain.getArg(2)) as? String }.getOrNull()
                }
                // The dedicated validator also sees normal badges; never classify those as promo activity.
                if (!contract.blocksAdmission(true, couponOnly, task)) return@Hooker chain.proceed()
                AdRuntimeEvidence.record(id+"Triggered")
                FeatureTrace.featureBatched(contract.FEATURE_KEY, FeatureTrace.Stage.TRIGGERED, detail,id)
                if (!enabled()) return@Hooker chain.proceed()
                AdRuntimeEvidence.record(id+"Blocked")
                FeatureTrace.featureBatched(contract.FEATURE_KEY, FeatureTrace.Stage.APPLIED, "popup admission declined",id)
                false
            })
        }
        val stage = if (registered) FeatureTrace.Stage.REGISTERED else FeatureTrace.Stage.ERROR
        FeatureTrace.feature(contract.FEATURE_KEY, stage, detail,id)
        if (registered) LogUtil.info("底栏电商促销: 原生展示入口已注册 "+id)
    }
}

