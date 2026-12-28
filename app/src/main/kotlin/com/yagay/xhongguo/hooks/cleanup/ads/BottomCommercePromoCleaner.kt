package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.json.JSONObject

internal object BottomCommercePromoCleaner {
    private data class Binding(val method: Method, val taskKey: Field?)
    private data class PopupBinding(val method:Method,val metadata:Field)
    private val popupKey=NativeContractRegistry.Key("bottom-commerce-popup-queue",PopupBinding::class.java)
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
            val field=(if(kmp)match.modelTaskKey?.let(carrier::getDeclaredField) else bubble?.getDeclaredField("taskKey"))?.apply {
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
                    val text=chain.getArg(0) as? String
                    // In the KMP contract a non-null carrier can accompany a clear.
                    val hasPresentation=if(kmp) !text.isNullOrEmpty() else model!=null || !text.isNullOrEmpty()
                    contract.blocksPresentation(true,chain.getArg(2) as? String,modelKey,hasPresentation)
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
        if(registered && kmp) {
            FeatureTrace.feature(contract.FEATURE_KEY,
                if(binding.taskKey==null)FeatureTrace.Stage.MISSING else FeatureTrace.Stage.MATCHED,
                if(binding.taskKey==null)"KMP carrier task identity unavailable" else "KMP carrier task identity bound",id)
        }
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
        val accepted=NativeContractRegistry.accept(loader, if (couponOnly)couponKey else commonKey, binding)
        if(accepted && !couponOnly)match.popupQueue?.let { acceptPopupQueue(loader,it) }
        return accepted
    }

    private fun acceptPopupQueue(loader:ClassLoader,match:BottomCommercePromoContract.PopupQueue) {
        val id=contract.POPUP_ENQUEUE_ID
        val binding=runCatching {
            val owner=Class.forName(match.owner,false,loader)
            val payload=Class.forName(match.payload,false,loader)
            val method=owner.getDeclaredMethod(match.method,payload).apply {
                require(returnType==Void.TYPE && Modifier.isStatic(modifiers) &&
                    !Modifier.isAbstract(modifiers) && !Modifier.isNative(modifiers) && !isBridge && !isSynthetic)
                isAccessible=true
            }
            val metadata=payload.getDeclaredField(match.metadata).apply {
                require(type==JSONObject::class.java && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            PopupBinding(method,metadata)
        }.getOrNull()
        val accepted=binding!=null && NativeContractRegistry.accept(loader,popupKey,binding)
        FeatureTrace.feature(contract.FEATURE_KEY,if(accepted)FeatureTrace.Stage.MATCHED else FeatureTrace.Stage.MISSING,
            if(accepted)"typed commerce popup enqueue" else "popup queue contract validation failed",id)
    }

    fun popupQueueReady(loader:ClassLoader)=NativeContractRegistry.get(loader,popupKey)!=null

    fun installPopupQueue(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,popupKey) ?: return
        val id=contract.POPUP_ENQUEUE_ID
        val registered=audit.attempt(id,binding.method.toGenericString()) {
            NativeHookRegistrar.install(module,binding.method,"xh_"+id,Hooker { chain ->
                val task=FeatureFaultGuard.prepare(popupKey.id) {
                    chain.getArg(0)?.let { (binding.metadata.get(it) as? JSONObject)
                        ?.opt(contract.POPUP_TASK_METADATA) as? String }
                }
                if(!contract.blocksAdmission(true,true,task))return@Hooker chain.proceed()
                AdRuntimeEvidence.record(id+"Triggered")
                FeatureTrace.featureBatched(contract.FEATURE_KEY,FeatureTrace.Stage.TRIGGERED,"coupon popup enqueue",id)
                if(FeatureFaultGuard.prepare(popupKey.id) { enabled() }!=true)return@Hooker chain.proceed()
                // No popup ticket, no click/dismiss callbacks, and no changes to shared state.
                AdRuntimeEvidence.record(id+"Blocked")
                FeatureTrace.featureBatched(contract.FEATURE_KEY,FeatureTrace.Stage.APPLIED,"coupon suppressed before enqueue",id)
                null
            })
        }
        FeatureTrace.feature(contract.FEATURE_KEY,if(registered)FeatureTrace.Stage.REGISTERED else FeatureTrace.Stage.ERROR,
            binding.method.toGenericString(),id)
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

