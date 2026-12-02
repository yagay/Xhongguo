package com.yagay.xhongguo.hooks

import java.util.concurrent.atomic.AtomicReference

/** One exact request at a time. Equal values never finish a replacement. */
internal class RequestSlot<T:Any> {
    private val active=AtomicReference<T?>()
    fun current():T?=active.get()
    fun begin(request:T)=active.compareAndSet(null,request)
    fun finish(request:T)=active.compareAndSet(request,null)
    fun replace(request:T):T?=active.getAndSet(request)
    fun reset():T?=active.getAndSet(null)
}

/** A shared execution loop with per-port preflight and reentrant validation.
 * A skipped lifecycle port does not prevent scoped cleanup later in the list. */
internal object OrderedPortExecution {
    fun <P> dispatch(ports:List<P>,id:(P)->String,allowed:(P)->Boolean,
                     stopOnInvalid:Boolean,isolate:(String,()->Unit)->Unit,apply:(P)->Unit) {
        for(port in ports) {
            if(!allowed(port)) { if(stopOnInvalid)return else continue }
            isolate(id(port)) { if(allowed(port))apply(port) }
        }
    }
}
