package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object DynamicPromoCleaner {
    private val policy=DynamicPromoPolicy
    private data class CouponBinding(val entry:Method,val finish:Method)
    private data class MineBinding(val entry:Method,val model:Class<*>,val material:Field,val activity:Field,
                                   val changedIndex:Int)
    private val couponKey=NativeContractRegistry.Key(DynamicPromoPolicy.COUPON_ROUTE,CouponBinding::class.java)
    private val mineKey=NativeContractRegistry.Key(DynamicPromoPolicy.MINE_ROUTE,MineBinding::class.java)
    fun hasCoupon(loader:ClassLoader)=NativeContractRegistry.get(loader,couponKey)!=null
    fun hasMine(loader:ClassLoader)=NativeContractRegistry.get(loader,mineKey)!=null
    private fun concrete(method:Method,static:Boolean):Boolean =
        method.returnType==Void.TYPE && Modifier.isStatic(method.modifiers)==static &&
            !Modifier.isAbstract(method.modifiers) && !Modifier.isNative(method.modifiers) &&
            !method.isBridge && !method.isSynthetic
    fun acceptCoupon(loader:ClassLoader,m:DynamicPromoPolicy.Coupon):Boolean {
        val binding=runCatching {
            val host=Class.forName(m.owner,false,loader)
            val state=Class.forName(m.state,false,loader)
            val function=Class.forName(policy.FUNCTION,false,loader)
            require(function.isInterface)
            val string=String::class.java
            val entry=host.getDeclaredMethod(m.method,string,Integer.TYPE,string,function,function,state,function)
            require(concrete(entry,false))
            CouponBinding(entry.apply { isAccessible=true },function.getMethod("invoke"))
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,couponKey,binding)
    }
    fun acceptMine(loader:ClassLoader,m:DynamicPromoPolicy.Carousel):Boolean {
        val binding=runCatching {
            val owner=Class.forName(policy.CAROUSEL,false,loader)
            val model=Class.forName(m.model,false,loader)
            val composer=Class.forName(policy.COMPOSER,false,loader)
            val entry=owner.declaredMethods.single {
                val args=it.parameterTypes.toList()
                val index=args.indexOf(composer)
                it.name==m.method && args.firstOrNull()==List::class.java && concrete(it,true) &&
                    index>0 && args.drop(index+1).let { masks->masks.size in 2..3 && masks.all { t->t==Integer.TYPE } }
            }
            fun identityField(name:String)=model.getDeclaredField(name).apply {
                require(type==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true
            }
            MineBinding(entry.apply { isAccessible=true },model,identityField(m.material),identityField(m.activity),
                entry.parameterTypes.indexOf(composer)+1)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,mineKey,binding)
    }

    fun installCoupon(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,couponKey) ?: return
        val id=policy.COUPON_ID
        audit.attempt(id,binding.entry.toGenericString()) {
            NativeHookRegistrar.install(module,binding.entry,"xh_"+id,Hooker { chain->
                val kind=chain.getArg(2)
                if(!policy.blockCoupon(true,kind))return@Hooker chain.proceed()
                FeatureTrace.route(id,FeatureTrace.Stage.TRIGGERED,"coupon tip admission")
                if(!enabled())return@Hooker chain.proceed()
                // Original admission uses this same completion when it declines.
                // Never call show/click handlers or treat a suppressed tip as claimed.
                chain.getArg(6)?.let { callback->
                    runCatching { binding.finish.invoke(callback) }.onFailure {
                        FeatureTrace.route(id,FeatureTrace.Stage.ERROR,"native completion failed")
                        LogUtil.warn("悬浮消费券提示: 原生完成回调失败 "+it.javaClass.simpleName)
                    }
                }
                AdRuntimeEvidence.record(id+"Blocked")
                FeatureTrace.route(id,FeatureTrace.Stage.APPLIED,"coupon tip declined")
                null
            })
        }
    }

    fun installMine(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        val binding=NativeContractRegistry.get(loader,mineKey) ?: return
        val id=policy.MINE_ID
        audit.attempt(id,binding.entry.toGenericString()) {
            NativeHookRegistrar.install(module,binding.entry,"xh_"+id,Hooker { chain->
                if(!enabled())return@Hooker chain.proceed()
                val original=chain.getArg(0) as? List<*> ?: return@Hooker chain.proceed()
                val filtered=runCatching {
                    policy.filterCarousel(original) { item->
                        binding.model.isInstance(item) && policy.isActivity(
                            binding.material.get(item) as? String,binding.activity.get(item) as? String)
                    }
                }.getOrElse { return@Hooker chain.proceed() }
                if(filtered===original)return@Hooker chain.proceed()
                val args=chain.args.toTypedArray()
                val changed=args[binding.changedIndex] as? Int ?: return@Hooker chain.proceed()
                args[0]=filtered
                args[binding.changedIndex]=policy.invalidateFirstArg(changed)
                // Keep the native empty-list layout and Compose group lifecycle.
                val result=chain.proceed(args)
                FeatureTrace.route(id,FeatureTrace.Stage.APPLIED,"typed carousel activity rows filtered")
                result
            })
        }
    }
}
