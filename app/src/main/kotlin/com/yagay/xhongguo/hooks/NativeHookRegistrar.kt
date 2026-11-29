package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Shared legacy registration and trigger counters. Do not catch native
 * exceptions or repeat a native invocation to recover from module errors. */
internal class NativeHookRegistrar(private val module:MainHook,private val audit:HookBindingAudit) {
    fun methods(type:Class<*>,name:String,id:String,block:(XposedInterface.Chain)->Any?):Int {
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        return audit.methods(type,name,id) { method,index->
            module.hook(method).setId(id+"_"+index).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain->counter.incrementAndGet();block(chain) })
        }
    }
    fun constructors(type:Class<*>,id:String,block:(XposedInterface.Chain)->Any?) {
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        type.declaredConstructors.forEachIndexed { index,ctor->
            audit.attempt(id,ctor.toGenericString()) {
                module.hook(ctor).setId(id+"_"+index).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->counter.incrementAndGet();block(chain) })
            }
        }
    }
    companion object {
        fun proceed(chain:XposedInterface.Chain,args:Array<Any?>?):Any?=
            if(args==null)chain.proceed() else chain.proceed(args)
    }
}
