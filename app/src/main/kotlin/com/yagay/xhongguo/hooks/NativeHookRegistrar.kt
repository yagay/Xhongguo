package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Executable

/** Shared legacy registration and trigger counters. Do not catch native
 * exceptions or repeat a native invocation to recover from module errors. */
internal class NativeHookRegistrar(private val module:MainHook,private val audit:HookBindingAudit) {
    fun methods(type:Class<*>,name:String,id:String,block:(XposedInterface.Chain)->Any?):Int {
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        return audit.methods(type,name,id) { method,index->
            NativeHookRegistrar.install(module,method,id+"_"+index,Hooker { chain->counter.incrementAndGet();block(chain) })
        }
    }
    fun constructors(type:Class<*>,id:String,block:(XposedInterface.Chain)->Any?) {
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        type.declaredConstructors.forEachIndexed { index,ctor->
            audit.attempt(id,ctor.toGenericString()) {
                NativeHookRegistrar.install(module,ctor,id+"_"+index,Hooker { chain->counter.incrementAndGet();block(chain) })
            }
        }
    }
    fun exact(member:Executable,id:String,physicalId:String,block:(XposedInterface.Chain)->Any?):Boolean {
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        return audit.attempt(id,member.toGenericString()) {
            install(module,member,physicalId,Hooker { chain->counter.incrementAndGet();block(chain) })
        }
    }
    companion object {
        private val physical=linkedMapOf<Executable,MutableSet<String>>()
        @Synchronized fun physicalSummary():String {
            val overlaps=physical.filterValues { it.size>1 }
            return "members=${'${physical.size}'} hooks=${'${physical.values.sumOf { it.size }}'} overlaps=${'${overlaps.size}'}"
        }
        /** Shared physical registration; native exceptions remain native. */
        fun install(module:MainHook,member:Executable,physicalId:String,hooker:Hooker) {
            module.hook(member).setId(physicalId)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(hooker)
            synchronized(this) {
                val ids=physical.getOrPut(member) { linkedSetOf() }
                if(ids.add(physicalId) && ids.size>1)
                    com.yagay.xhongguo.LogUtil.info("Hook physical overlap: "+member.toGenericString()+" ids="+ids.joinToString())
            }
        }
        fun proceed(chain:XposedInterface.Chain,args:Array<Any?>?):Any?=
            if(args==null)chain.proceed() else chain.proceed(args)
    }
}
