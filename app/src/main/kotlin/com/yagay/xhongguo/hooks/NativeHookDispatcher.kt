package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.FeatureTrace
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method

/** One native invocation for a set of independent read-only observers.
 * Capture before the native call; publish only after successful return.
 * Mutating interceptors are intentionally not routed through this API. */
internal class NativeHookDispatcher(private val audit:HookBindingAudit) {
    private class Route(val physicalId:String) {
        @Volatile var observers:List<Pair<String,(XposedInterface.Chain)->(() -> Unit)?>> = emptyList()
    }
    private val routes=HashMap<Method,Route>()
    @Synchronized fun observe(module:MainHook,method:Method,id:String,
                             capture:(XposedInterface.Chain)->(() -> Unit)?):Boolean {
        val signature=method.toGenericString()
        routes[method]?.let { route->
            if(route.observers.any { it.first==id })return true
            route.observers=route.observers+(id to capture)
            audit.shared(id,signature,route.physicalId)
            return true
        }
        val route=Route(id)
        route.observers=listOf(id to capture)
        val installed=audit.attempt(id,signature) {
            module.hook(method).setId("xh_observe_"+id)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain->
                    val pending=ArrayList<Pair<String,()->Unit>>(route.observers.size)
                    for((key,observer) in route.observers) {
                        val after=FeatureFaultGuard.prepare(key+":capture") { observer(chain) }
                        if(after!=null)pending.add(key to after)
                    }
                    val result=chain.proceed()
                    for((key,after) in pending.asReversed())FeatureFaultGuard.run(key+":publish") { after() }
                    result
                })
        }
        if(installed)routes[method]=route
        return installed
    }
}
