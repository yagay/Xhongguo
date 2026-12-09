package com.yagay.xhongguo.hooks

/** Ordered independent publication ports. Reuse resolved roles for retries.
 * A discovered candidate does not count as a registered feature. */
internal class DiscoveredFeaturePublication(private val audit:HookBindingAudit?=null,private val report:(String,Throwable)->Unit) {
    private val pending=linkedMapOf<String,HookPortResult.Result>()
    class Pending(val results:Map<String,HookPortResult.Result>):IllegalStateException(
        "DEX publication pending: "+results.keys.joinToString()) {
        val registrationRetry get()=results.values.any { it.state==HookPortResult.State.FAILED || it.state==HookPortResult.State.EXECUTED_UNCONFIRMED }
    }
    fun port(id:String,work:()->Unit)=execute(id,null,work)
    fun port(id:String,ready:()->Boolean,work:()->Unit)=execute(id,ready,work)
    private fun execute(id:String,ready:(()->Boolean)?,work:()->Unit) {
        val result=HookPortResult.execute(id,audit,ready,work)
        if(result.retry) {
            pending[id]=result
            if(result.state==HookPortResult.State.FAILED)
                runCatching { report(id,IllegalStateException(result.detail)) }
        } else pending.remove(id)
    }
    fun finish() {
        if(pending.isNotEmpty())throw Pending(pending.toMap())
    }
}
