package com.yagay.xhongguo.hooks

import java.util.IdentityHashMap

/** Per-renderer claims over the physical extra Surface. The SDK operation
 * number is not a channel index. The caller serializes calls with its lease. */
internal class ExtraOutputClaims {
    enum class Kind { OPTION, ADD, REMOVE, CLEAR_ALL, UNKNOWN }
    class Ticket internal constructor(val serial:Long,val kind:Kind,val target:Any?,val enable:Boolean,
                                      internal val isolated:Boolean)
    private var serial=0L
    private var latestCompleted=0L
    private var optionBusy=false
    private var uncertain=false
    private val outputs=IdentityHashMap<Any,Boolean>()
    private val pending=linkedMapOf<Long,Ticket>()
    fun begin(kind:Kind,target:Any?=null,enable:Boolean=false):Ticket {
        val t=Ticket(++serial,kind,target,enable,pending.isEmpty())
        pending[t.serial]=t
        return t
    }
    fun finish(t:Ticket,success:Boolean):Boolean {
        if(pending.remove(t.serial)!==t)return false
        val ordered=t.serial>latestCompleted
        latestCompleted=maxOf(latestCompleted,t.serial)
        if(!success || !ordered) { uncertain=true;return false }
        when(t.kind) {
            Kind.OPTION->optionBusy=t.enable
            Kind.ADD->if(t.target!=null && (outputs.containsKey(t.target) || outputs.size<128))outputs[t.target]=true else uncertain=true
            Kind.REMOVE->if(t.target!=null)outputs.remove(t.target) else uncertain=true
            Kind.CLEAR_ALL->{
                outputs.clear()
                if(t.isolated && pending.isEmpty() && t.serial==serial)uncertain=false
            }
            Kind.UNKNOWN->uncertain=true
        }
        return true
    }
    fun inFlight()=pending.isNotEmpty()
    fun busy()=optionBusy || outputs.isNotEmpty() || uncertain || pending.isNotEmpty()
}
