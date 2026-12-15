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
        // System server must never run app-side audit callbacks under the WM lock.
        fun installSystemPreview(module: MainHook, member: java.lang.reflect.Method, hooker: Hooker) {
            module.hook(member).setId("seriesPreview" + member.parameterCount)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(hooker)
        }

        private val physical=linkedMapOf<Executable,MutableSet<String>>()
        private val physicalIds=linkedSetOf<String>()
        private class Registrations {
            val installed=linkedMapOf<Executable,MutableSet<String>>()
            val pending=linkedSetOf<Pair<Executable,String>>()
        }
        private val byModule=WeakIdentityStore<MainHook,Registrations>()
        private val failureSequence=java.util.concurrent.atomic.AtomicLong()
        fun failureRevision():Long=failureSequence.get()
        @Synchronized fun registered(id:String):Boolean = id in physicalIds
        @Synchronized fun registeredPrefix(prefix:String):Boolean = physicalIds.any { it.startsWith(prefix) }
        @Synchronized fun physicalSummary():String {
            val overlaps=physical.filterValues { it.size>1 }
            return "members="+physical.size+" hooks="+physical.values.sumOf { it.size }+" overlaps="+overlaps.size
        }
        /** Shared physical registration; native exceptions remain native. */
        @Synchronized fun install(module:MainHook,member:Executable,physicalId:String,hooker:Hooker) {
            val state=byModule.getOrPut(module) { Registrations() }
            val registered=state.installed.getOrPut(member) { linkedSetOf() }
            if(physicalId in registered)return
            val key=member to physicalId
            check(state.pending.add(key)) { "Hook registration still in flight: $physicalId" }
            try {
                module.hook(member).setId(physicalId)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                        MessageHookAudit.intercept(member,physicalId,hooker,chain)
                    })
                registered.add(physicalId)
            } catch(error:Throwable) {
                failureSequence.incrementAndGet()
                throw error
            } finally { state.pending.remove(key) }
            val ids=physical.getOrPut(member) { linkedSetOf() }
            physicalIds.add(physicalId)
            if(ids.add(physicalId) && ids.size>1)
                runCatching { com.yagay.xhongguo.LogUtil.info("Hook physical overlap: "+member.toGenericString()+" ids="+ids.joinToString()) }
        }
        fun proceed(chain:XposedInterface.Chain,args:Array<Any?>?):Any?=
            if(args==null)chain.proceed() else chain.proceed(args)
    }
}
