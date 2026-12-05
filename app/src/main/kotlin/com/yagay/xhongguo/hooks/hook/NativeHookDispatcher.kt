package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.FeatureTrace
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Executable
import java.lang.reflect.Method

/** One native invocation for read-only observers including DTO results and
 * constructors. Mutating interceptors deliberately remain separate. */
internal class NativeHookDispatcher(private val audit:HookBindingAudit) {
    private class Route(val ownerRouteId:String) {
        @Volatile var observers:List<Pair<String,(XposedInterface.Chain)->((Any?)->Unit)?>> = emptyList()
    }
    private val routes=HashMap<Executable,Route>()
    private val installing=HashSet<Executable>()
    fun observe(module:MainHook,method:Method,id:String,
                capture:(XposedInterface.Chain)->(() -> Unit)?):Boolean =
        register(module,method,id,"xh_observe_"+id) { chain->
            capture(chain)?.let { after->{ _:Any?->after() } }
        }

    fun observeAfter(module:MainHook,member:Executable,id:String,
                     after:(XposedInterface.Chain,Any?)->Unit):Boolean =
        observeAfter(module,member,id,id,after)

    fun observeAfter(module:MainHook,member:Executable,id:String,physicalId:String,
                     after:(XposedInterface.Chain,Any?)->Unit):Boolean =
        register(module,member,id,physicalId) { chain->{ result->after(chain,result) } }

    @Synchronized private fun register(module:MainHook,member:Executable,id:String,physicalId:String,
                             capture:(XposedInterface.Chain)->((Any?)->Unit)?):Boolean {
        val signature=member.toGenericString()
        val counter=FeatureTrace.counter(id,FeatureTrace.Stage.TRIGGERED)
        val counted:(XposedInterface.Chain)->((Any?)->Unit)? = { chain->counter.incrementAndGet();capture(chain) }
        routes[member]?.let { route->
            if(route.observers.any { it.first==id })return true
            if(!audit.shared(id,signature,route.ownerRouteId))return false
            route.observers=route.observers+(id to counted)
            return true
        }
        if(!installing.add(member))return false
        val route=Route(id)
        route.observers=listOf(id to counted)
        val installed=try { audit.attempt(id,signature) {
            NativeHookRegistrar.install(module,member,physicalId,Hooker { chain->
                    NativeObserverPipeline.invokeResult(route.observers,chain,
                        captureGuard={ key,work->FeatureFaultGuard.prepare(key+":capture",work) },
                        publishGuard={ key,work->FeatureFaultGuard.run(key+":publish",work) },
                        native={ chain.proceed() })
                })
        }
        } finally { installing.remove(member) }
        if(installed)routes[member]=route
        return installed
    }
}
